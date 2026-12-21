package in.srinithamizh.oxyvault.controller;

import in.srinithamizh.oxyvault.dto.LoanRequest;
import in.srinithamizh.oxyvault.entity.Loan;
import in.srinithamizh.oxyvault.security.UserPrincipal;
import in.srinithamizh.oxyvault.service.LoanService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/loans")
@RequiredArgsConstructor
public class LoanController {
    private final LoanService service;

    @DeleteMapping("/{id}")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal UserPrincipal user, @PathVariable UUID id,
                       @Valid @RequestBody LoanService.DeleteConfirmation confirmation) {
        service.delete(user.getId(), id, false, confirmation);
    }

    @GetMapping
    public List<Loan> list(@AuthenticationPrincipal UserPrincipal user) {
        return service.list(user.getId(), false);
    }

    @PostMapping
    public Loan create(@AuthenticationPrincipal UserPrincipal user, @Valid @RequestBody LoanRequest request) {
        return service.create(user.getId(), request);
    }

    @PostMapping("/{id}/payments")
    public Loan pay(@AuthenticationPrincipal UserPrincipal user, @PathVariable UUID id,
                    @Valid @RequestBody LoanRequest.Repayment request) {
        return service.pay(user.getId(), id, request);
    }
}
