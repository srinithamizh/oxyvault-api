package in.srinithamizh.oxyvault.service;

import in.srinithamizh.oxyvault.audit.AuditLog;
import org.springframework.security.authentication.BadCredentialsException;
import in.srinithamizh.oxyvault.dto.AuthRequest;
import in.srinithamizh.oxyvault.dto.AuthResponse;
import in.srinithamizh.oxyvault.dto.RegisterRequest;
import in.srinithamizh.oxyvault.crypto.FieldCipher;
import in.srinithamizh.oxyvault.entity.User;
import in.srinithamizh.oxyvault.enums.Role;
import in.srinithamizh.oxyvault.exception.UserAlreadyExistsException;
import in.srinithamizh.oxyvault.exception.UserNotFoundException;
import in.srinithamizh.oxyvault.jwt.JwtService;
import in.srinithamizh.oxyvault.repository.UserRepository;
import in.srinithamizh.oxyvault.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {
    private final AuditLog audit;

    private final FieldCipher cipher;
    private final UserRepository userRepository;
    private final AccountChanges accountChanges;
    private final DefaultCategories defaultCategories;

    private final PasswordEncoder passwordEncoder;

    private final AuthenticationManager authenticationManager;

    private final JwtService jwtService;

    @Transactional
    public void register(RegisterRequest request) {
        String username = request.username().trim();
        // Locale.ROOT: a plain toLowerCase() breaks under some default locales (e.g. Turkish "I").
        String email = request.email().trim().toLowerCase(Locale.ROOT);

        if (userRepository.existsByUsername(username)) {
            throw new UserAlreadyExistsException("Username already exists");
        }

        if (userRepository.existsByEmailLookup(cipher.emailLookup(email))) {
            throw new UserAlreadyExistsException("Email already registered");
        }

        User user = User.builder()
                .firstName(request.firstName().trim())
                .lastName(request.lastName().trim())
                .username(username)
                .email(email)
                .emailLookup(cipher.emailLookup(email))
                .password(passwordEncoder.encode(request.password()))
                .role(Role.USER)
                .categoriesInitialized(true)
                .build();

        try {
            userRepository.saveAndFlush(user);
            defaultCategories.createForNewUser(user.getId());
            accountChanges.directoryChanged(null);
            audit.registered(user.getId());
            log.info("Registered user id={}", user.getId());
        } catch (DataIntegrityViolationException e) {
            // Two concurrent registrations can both pass the exists checks above;
            // the unique constraints are the real guard, so report it as a conflict, not a 500.
            log.debug("Registration rejected by a database constraint type={}", e.getClass().getSimpleName());
            throw new UserAlreadyExistsException("Username or email already registered");
        }
    }

    public AuthResponse login(AuthRequest request) {
        String identifier = request.identifier().trim();
        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(identifier, request.password()));
        } catch (BadCredentialsException invalid) {
            var user = identifier.contains("@") ? userRepository.findByEmailLookup(cipher.emailLookup(identifier))
                    : userRepository.findByUsername(identifier);
            user.ifPresent(account -> audit.signIn(account.getId(), false));
            throw invalid;
        }

        // The principal was already loaded during authentication, so no second user query is needed.
        // instanceof is false for null, so this also covers the null case.
        if (!(authentication.getPrincipal() instanceof UserPrincipal principal)) {
            throw new IllegalStateException("Unexpected principal after successful authentication");
        }

        audit.signIn(principal.getId(), true);
        log.info("Successful login for user id={}", principal.getId());
        return new AuthResponse(jwtService.generateToken(principal), principal.getProfile());
    }

    public boolean isUsernameExists(String username) {
        return !userRepository.existsByUsername(username.trim());
    }

    @Transactional
    public void logout(String username) {
        // Single atomic UPDATE: no read-modify-write, and concurrent logouts cannot lose an increment.
        if (userRepository.incrementTokenVersion(username) == 0) {
            throw new UserNotFoundException("User not found");
        }
        accountChanges.sessionRevoked(username);
        log.info("Revoked active tokens during logout");
    }
}
