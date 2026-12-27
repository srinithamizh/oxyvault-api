package in.srinithamizh.oxyvault.controller;

import in.srinithamizh.oxyvault.dto.LoanRequest;
import in.srinithamizh.oxyvault.entity.Loan;
import in.srinithamizh.oxyvault.enums.DebitKind;
import in.srinithamizh.oxyvault.security.UserPrincipal;
import in.srinithamizh.oxyvault.service.LoanService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/investments")
@RequiredArgsConstructor
public class InvestmentController {
    private final LoanService service;

    @DeleteMapping("/{id}")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal UserPrincipal user, @PathVariable UUID id,
                       @Valid @RequestBody LoanService.DeleteConfirmation confirmation) {
        service.delete(user.getId(), id, true, confirmation);
    }

    @GetMapping
    public List<Loan> list(@AuthenticationPrincipal UserPrincipal user) {
        return service.list(user.getId(), true);
    }

    @PostMapping
    public Loan create(@AuthenticationPrincipal UserPrincipal user, @Valid @RequestBody LoanRequest request) {
        if (request.kind() == null || request.kind() == DebitKind.DEBIT) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose an investment type.");
        }
        return service.create(user.getId(), request);
    }

    @PutMapping("/{id}")
    public Loan edit(@AuthenticationPrincipal UserPrincipal user, @PathVariable UUID id,
                     @RequestParam int expectedPayments, @Valid @RequestBody LoanRequest request) {
        return service.editInvestment(user.getId(), id, expectedPayments, request);
    }

    @PostMapping("/{id}/payments")
    public Loan pay(@AuthenticationPrincipal UserPrincipal user, @PathVariable UUID id,
                    @Valid @RequestBody LoanRequest.Repayment request) {
        return service.payInvestment(user.getId(), id, request);
    }
}
