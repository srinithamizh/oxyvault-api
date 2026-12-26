package in.srinithamizh.oxyvault.dto;

import in.srinithamizh.oxyvault.enums.Role;

import java.util.UUID;

public record UserProfile(UUID id, String name,  String username, String email, Role role) {
    public UserProfile(UUID id, String firstName, String lastName, String username, String email, Role role) {
        this(id, firstName + " " + lastName, username, email, role);
    }
}
