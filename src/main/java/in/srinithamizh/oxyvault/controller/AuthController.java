package in.srinithamizh.oxyvault.controller;

import in.srinithamizh.oxyvault.dto.AuthRequest;
import in.srinithamizh.oxyvault.jwt.SessionCookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import in.srinithamizh.oxyvault.dto.RegisterRequest;
import in.srinithamizh.oxyvault.service.AuthService;
import jakarta.validation.Valid;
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

    @PostMapping("/register")
    public ResponseEntity<String> register(@Valid @RequestBody RegisterRequest request) {
        authService.register(request);
        return ResponseEntity.status(HttpStatus.CREATED).body("User registered successfully");
    }

    @PostMapping("/login")
    public ResponseEntity<Void> login(@Valid @RequestBody AuthRequest request, HttpServletRequest http) {
        String token = authService.login(request).accessToken();
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookie.header(token, http)).build();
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
