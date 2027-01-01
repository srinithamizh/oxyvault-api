package in.srinithamizh.oxyvault.service;

import in.srinithamizh.oxyvault.crypto.FieldCipher;
import in.srinithamizh.oxyvault.entity.User;
import in.srinithamizh.oxyvault.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class PasswordRecovery {
    private final UserRepository users;
    private final FieldCipher cipher;
    private final PasswordEncoder encoder;
    private final AuthService auth;

    @Transactional
    public boolean reset(String email, String password) {
        return users.findForUpdateByEmailLookup(cipher.emailLookup(email))
                .map(user -> update(user, password)).orElse(false);
    }

    @Transactional
    public boolean change(String username, String current, String password) {
        return users.findForUpdateByUsername(username)
                .filter(user -> encoder.matches(current, user.getPassword()))
                .map(user -> update(user, password)).orElse(false);
    }

    private boolean update(User user, String password) {
        if (encoder.matches(password, user.getPassword())) return false;
        user.setPassword(encoder.encode(password));
        users.flush();
        auth.logout(user.getUsername());
        return true;
    }
}
