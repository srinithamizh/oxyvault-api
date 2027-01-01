package in.srinithamizh.oxyvault.controller;

import in.srinithamizh.oxyvault.dto.AuthRequest;
import in.srinithamizh.oxyvault.dto.SessionProfile;
import in.srinithamizh.oxyvault.jwt.SessionCookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import in.srinithamizh.oxyvault.dto.RegisterRequest;
import in.srinithamizh.oxyvault.service.AuthService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import in.srinithamizh.oxyvault.annotation.ValidPassword;
import in.srinithamizh.oxyvault.service.PasswordRecovery;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final SessionCookie cookie;
    private final PasswordRecovery recovery;

    record Reset(@NotBlank @Email @Size(max = 254) String email,
                 @ValidPassword String password) {}
    record Change(@NotBlank @Size(max = 72) String currentPassword, @ValidPassword String password) {}

    @PostMapping("/reset-password")
    public ResponseEntity<Void> reset(@Valid @RequestBody Reset input) {
        return ResponseEntity.status(recovery.reset(input.email(), input.password()) ? 204 : 400).build();
    }

    @PostMapping("/change-password")
    public ResponseEntity<Void> change(@Valid @RequestBody Change input, Authentication auth, HttpServletRequest http) {
        if (!recovery.change(auth.getName(), input.currentPassword(), input.password())) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie.header("", http)).build();
    }

    @PostMapping("/register")
    public ResponseEntity<String> register(@Valid @RequestBody RegisterRequest request) {
        authService.register(request);
        return ResponseEntity.status(HttpStatus.CREATED).body("User registered successfully");
    }

    @PostMapping("/login")
    public ResponseEntity<SessionProfile> login(@Valid @RequestBody AuthRequest request, HttpServletRequest http,
                                                @RequestParam(defaultValue = "false") boolean includeProfile) {
        var session = authService.login(request);
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookie.header(session.accessToken(), http))
                .body(includeProfile ? session.profile() : null);
    }

    @GetMapping("/validate-username")
    public ResponseEntity<Boolean> isUsernameExists(@RequestParam String username) {
        return ResponseEntity.ok(authService.isUsernameExists(username));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(Authentication authentication, HttpServletRequest http) {
        authService.logout(authentication.getName());

        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookie.header("", http)).build();
    }
}
