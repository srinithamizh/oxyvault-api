package in.srinithamizh.oxyvault.controller;

import in.srinithamizh.oxyvault.audit.AuditEntry.Area;
import in.srinithamizh.oxyvault.audit.AuditLog;
import in.srinithamizh.oxyvault.entity.TransactionFavorite;
import in.srinithamizh.oxyvault.enums.CategoryType;
import in.srinithamizh.oxyvault.enums.SourceType;
import in.srinithamizh.oxyvault.repository.CategoryRepository;
import in.srinithamizh.oxyvault.repository.PaymentMethodRepository;
import in.srinithamizh.oxyvault.repository.SourceRepository;
import in.srinithamizh.oxyvault.security.UserPrincipal;
import in.srinithamizh.oxyvault.service.FinanceChanges;
import jakarta.persistence.EntityManager;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/favorites")
@RequiredArgsConstructor
@Transactional
public class TransactionFavoriteController {
    private final EntityManager em;
    private final FinanceChanges changes;
    private final AuditLog audit;
    private final SourceRepository sources;
    private final CategoryRepository categories;
    private final PaymentMethodRepository methods;

    public record Template(@NotBlank @Size(max = 500) String description, @NotNull CategoryType kind,
                           @Positive @Digits(integer = 13, fraction = 2) BigDecimal amount,
                           @NotNull UUID sourceId, UUID paymentId, @NotNull UUID categoryId) {}

    @GetMapping
    @Transactional(readOnly = true)
    public List<TransactionFavorite> list(@AuthenticationPrincipal UserPrincipal user) {
        return em.createQuery("from TransactionFavorite f where f.ownerId = :owner order by f.id",
                TransactionFavorite.class).setParameter("owner", user.getId()).getResultList().stream()
                .sorted(java.util.Comparator.comparing(f -> f.description, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    @PostMapping
    @ResponseStatus(CREATED)
    public TransactionFavorite create(@AuthenticationPrincipal UserPrincipal user, @Valid @RequestBody Template input) {
        changes.mark(user.getId());
        var favorite = new TransactionFavorite();
        favorite.ownerId = user.getId();
        apply(favorite, input);
        em.persist(favorite);
        audit.record(user.getId(), Area.FINANCE, "Created favorite", favorite.id, favorite.description);
        return favorite;
    }

    @PutMapping("/{id}")
    @ResponseStatus(NO_CONTENT)
    public void edit(@AuthenticationPrincipal UserPrincipal user, @PathVariable UUID id,
                     @RequestParam long version, @Valid @RequestBody Template input) {
        var favorite = ownedForChange(user.getId(), id, version);
        apply(favorite, input);
        audit.record(user.getId(), Area.FINANCE, "Edited favorite", id, favorite.description);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(NO_CONTENT)
    public void remove(@AuthenticationPrincipal UserPrincipal user, @PathVariable UUID id, @RequestParam long version) {
        var favorite = ownedForChange(user.getId(), id, version);
        em.remove(favorite);
        audit.record(user.getId(), Area.FINANCE, "Removed favorite", id, favorite.description);
    }

    private TransactionFavorite ownedForChange(UUID owner, UUID id, long version) {
        changes.mark(owner);
        var favorite = em.createQuery("from TransactionFavorite f where f.ownerId = :owner and f.id = :id",
                TransactionFavorite.class).setParameter("owner", owner).setParameter("id", id).getSingleResultOrNull();
        if (favorite == null) throw new ResponseStatusException(NOT_FOUND, "Favorite not found.");
        if (version != favorite.version) throw new ResponseStatusException(CONFLICT, "Favorite changed. Reopen it to continue.");
        return favorite;
    }

    private void apply(TransactionFavorite favorite, Template input) {
        var owner = favorite.ownerId;
        var source = sources.findByIdAndUserId(input.sourceId(), owner)
                .orElseThrow(() -> new ResponseStatusException(BAD_REQUEST, "Choose a valid source."));
        source.requireActive();
        if (categories.findByIdAndUserId(input.categoryId(), owner).filter(c -> c.getType() == input.kind()).isEmpty())
            throw new ResponseStatusException(BAD_REQUEST, "Choose a matching category.");
        if (source.getType() == SourceType.CASH) {
            if (input.paymentId() != null) throw new ResponseStatusException(BAD_REQUEST, "Cash uses its own payment method.");
        } else if (input.paymentId() == null || methods.findByIdAndUserId(input.paymentId(), owner).isEmpty()) {
            throw new ResponseStatusException(BAD_REQUEST, "Choose a valid payment method.");
        }
        favorite.description = input.description().strip();
        favorite.kind = input.kind();
        favorite.amount = input.amount();
        favorite.sourceId = input.sourceId();
        favorite.paymentId = input.paymentId();
        favorite.categoryId = input.categoryId();
    }
}
