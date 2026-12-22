package in.srinithamizh.oxyvault.service;

import in.srinithamizh.oxyvault.audit.AuditLog;
import in.srinithamizh.oxyvault.audit.AuditEntry.Area;
import in.srinithamizh.oxyvault.dto.CategoryRequest;
import in.srinithamizh.oxyvault.dto.CategoryResponse;
import in.srinithamizh.oxyvault.entity.Category;
import in.srinithamizh.oxyvault.entity.User;
import in.srinithamizh.oxyvault.enums.CategoryType;
import in.srinithamizh.oxyvault.exception.CategoryNotFoundException;
import in.srinithamizh.oxyvault.exception.TransactionReferenceConflictException;
import in.srinithamizh.oxyvault.exception.UserNotFoundException;
import in.srinithamizh.oxyvault.repository.CategoryRepository;
import in.srinithamizh.oxyvault.repository.TransactionRepository;
import in.srinithamizh.oxyvault.repository.UserRepository;
import in.srinithamizh.oxyvault.schedule.ScheduleReferences;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class CategoryService {
    private final AuditLog audit;
    private final FinanceChanges changes;
    private final ScheduleReferences schedules;

    private final CategoryRepository categoryRepository;
    private final TransactionRepository transactionRepository;
    private final UserRepository userRepository;

    @Transactional(readOnly = true)
    public List<CategoryResponse> getCategories(UUID userId, CategoryType type) {
        List<Category> categories = type == null
                ? categoryRepository.findAllByUserIdOrderByNameAsc(userId)
                : categoryRepository.findAllByUserIdAndTypeOrderByNameAsc(userId, type);
        log.debug("Listed categories count={} typeFilter={}", categories.size(), type != null);
        return categories.stream()
                .map(CategoryService::toResponse)
                .toList();
    }

    @Transactional
    public CategoryResponse createCategory(UUID userId, CategoryRequest request) {
        changes.mark(userId);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new UserNotFoundException("User not found"));
        Category category = Category.builder()
                .name(capitalizeWords(request.name()))
                .user(user)
                .type(request.type())
                .build();
        var saved = categoryRepository.save(category);
        audit.record(userId, Area.SETTINGS, "Created category", saved.getId(),
                saved.getName());
        log.info("Created category id={} for user id={}", saved.getId(), userId);
        return toResponse(saved);
    }

    @Transactional
    public CategoryResponse updateCategory(UUID userId, UUID categoryId, CategoryRequest request) {
        changes.mark(userId);
        Category category = findOwnedCategory(userId, categoryId);
        if (category.getType() != request.type()) schedules.checkCategory(userId, categoryId);
        if (category.getType() != request.type() && transactionRepository.existsByCategoryId(categoryId)) {
            throw new TransactionReferenceConflictException(
                    "You can't change this category's type because it is recorded in a transaction."
            );
        }
        category.setName(capitalizeWords(request.name()));
        category.setType(request.type());
        audit.record(userId, Area.SETTINGS, "Updated category", category.getId(),
                category.getName());
        log.info("Updated category id={} for user id={}", categoryId, userId);
        return toResponse(category);
    }

    @Transactional
    public void deleteCategory(UUID userId, UUID categoryId) {
        changes.mark(userId);
        Category category = findOwnedCategory(userId, categoryId);
        schedules.checkCategory(userId, categoryId);
        if (transactionRepository.existsByCategoryId(categoryId)) {
            throw new TransactionReferenceConflictException(
                    "You can't delete this category because it is recorded in a transaction. "
                            + "Update the transaction and then delete this category."
            );
        }
        categoryRepository.delete(category);
        audit.record(userId, Area.SETTINGS, "Deleted category", category.getId(),
                category.getName());
        log.info("Deleted category id={} for user id={}", categoryId, userId);
    }

    // Preserve acronyms and internal capitals such as UPI and HDFC.
    static String capitalizeWords(String name) {
        var result = new StringBuilder();
        boolean start = true;
        for (int i = 0; i < name.length();) {
            int c = name.codePointAt(i);
            result.appendCodePoint(start ? Character.toTitleCase(c) : c);
            start = Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '-' || c == '/';
            i += Character.charCount(c);
        }
        return result.toString().trim();
    }

    private Category findOwnedCategory(UUID userId, UUID categoryId) {
        return categoryRepository.findByIdAndUserIdForUpdate(categoryId, userId)
                .orElseThrow(() -> new CategoryNotFoundException("Category not found"));
    }

    private static CategoryResponse toResponse(Category category) {
        return new CategoryResponse(
                category.getId(),
                category.getName(),
                category.getUser().getId(),
                category.getType()
        );
    }
}
