package in.srinithamizh.oxyvault.controller;

import in.srinithamizh.oxyvault.security.UserPrincipal;
import in.srinithamizh.oxyvault.service.AccountChanges;
import in.srinithamizh.oxyvault.service.AccountChanges.Appearance;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/profile/appearance")
public class AppearanceController {
    private final AccountChanges changes;

    @GetMapping
    public Appearance get(@AuthenticationPrincipal UserPrincipal user) {
        return changes.appearance(user.getId());
    }

    @PatchMapping
    public Appearance update(@AuthenticationPrincipal UserPrincipal user, @Valid @RequestBody Appearance patch) {
        return changes.updateAppearance(user.getId(), patch);
    }
}
