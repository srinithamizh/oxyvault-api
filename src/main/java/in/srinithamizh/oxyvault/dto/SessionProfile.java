package in.srinithamizh.oxyvault.dto;

import in.srinithamizh.oxyvault.entity.User;
import in.srinithamizh.oxyvault.enums.Role;
import java.util.UUID;

/** Only the signed-in user can see these preferences and revision. */
public record SessionProfile(UUID id, String name, String username, String email, Role role,
                             String mode, String accent, String revision) {
    public static SessionProfile from(User user) {
        String revision = user.getFinanceRevision() + (user.getAccountRevision() == 0 ? "" : "." + user.getAccountRevision());
        return new SessionProfile(user.getId(), user.getFirstName() + " " + user.getLastName(),
                user.getUsername(), user.getEmail(), user.getRole(), user.getThemeMode(), user.getAccent(), revision);
    }
}
