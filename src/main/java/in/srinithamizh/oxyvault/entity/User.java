package in.srinithamizh.oxyvault.entity;

import in.srinithamizh.oxyvault.crypto.EncryptedText;
import com.fasterxml.jackson.annotation.JsonIgnore;
import in.srinithamizh.oxyvault.enums.Role;
import jakarta.persistence.*;
import lombok.*;

import java.util.UUID;


@Table(name="users")
@Getter
@Setter
@Entity
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Convert(converter = EncryptedText.UserFirstName.class)
    @Column(name = "first_name", nullable = false, columnDefinition = "text")
    private String firstName;

    @Convert(converter = EncryptedText.UserLastName.class)
    @Column(name = "last_name", nullable = false, columnDefinition = "text")
    private String lastName;

    @Column(nullable = false, unique = true, length = 50)
    private String username;

    @Convert(converter = EncryptedText.UserEmail.class)
    @Column(name = "email", nullable = false, columnDefinition = "text")
    private String email;

    @JsonIgnore
    @Column(nullable = false, unique = true, length = 64)
    private String emailLookup;

    @JsonIgnore
    @Column(nullable = false)
    private String password;

    @Column(nullable = false)
    @Enumerated(EnumType.STRING)
    private Role role;

    @JsonIgnore
    @Column(name = "finance_revision", columnDefinition = "bigint default 0", nullable = false,
            insertable = false, updatable = false)
    private long financeRevision;

    @JsonIgnore
    @Column(name = "categories_initialized", columnDefinition = "boolean default false", nullable = false, updatable = false)
    private boolean categoriesInitialized;

    @JsonIgnore
    @Column(name = "account_revision", columnDefinition = "bigint default 0", nullable = false,
            insertable = false, updatable = false)
    private long accountRevision;

    @JsonIgnore
    @Column(name = "theme_mode", length = 12, insertable = false, updatable = false)
    private String themeMode;

    @JsonIgnore
    @Column(length = 12, insertable = false, updatable = false)
    private String accent;

    // Not unique: every user starts at 0 and it is bumped on logout.
    // @Builder.Default is required, otherwise the builder ignores "= 0L" and inserts null.
    @JsonIgnore
    @Column(name = "token_version", nullable = false)
    @Builder.Default
    private Long tokenVersion = 0L;
}
