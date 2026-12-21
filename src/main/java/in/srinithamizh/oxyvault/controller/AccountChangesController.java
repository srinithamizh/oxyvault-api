package in.srinithamizh.oxyvault.controller;

import in.srinithamizh.oxyvault.security.UserPrincipal;
import in.srinithamizh.oxyvault.service.AccountSubscriptions;
import in.srinithamizh.oxyvault.service.AccountSubscriptions.Revision;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.async.DeferredResult;

@RestController
@RequiredArgsConstructor
public class AccountChangesController {
    private final AccountSubscriptions clients;

    // Existing clients and proxies without streaming support use the same notification feed.
    @GetMapping({"/changes", "/finance/changes"})
    public DeferredResult<Revision> changes(@AuthenticationPrincipal UserPrincipal user,
                                            @RequestParam(defaultValue = "") String since) {
        return clients.waitForChange(user.getId(), since);
    }
}
