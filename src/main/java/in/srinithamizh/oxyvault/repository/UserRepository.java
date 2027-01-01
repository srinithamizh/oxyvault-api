package in.srinithamizh.oxyvault.repository;

import in.srinithamizh.oxyvault.dto.UserProfile;
import in.srinithamizh.oxyvault.entity.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {

    @Query("""
            select new in.srinithamizh.oxyvault.security.UserPrincipal(u.id, u.username, u.role, u.tokenVersion)
            from User u where u.username = :username
            """)
    Optional<in.srinithamizh.oxyvault.security.UserPrincipal> findSessionPrincipal(String username);

    Optional<User> findByUsername(String username);

    Optional<User> findByEmailLookup(String emailLookup);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<User> findForUpdateByEmailLookup(String emailLookup);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<User> findForUpdateByUsername(String username);

    boolean existsByUsername(String username);

    boolean existsByEmailLookup(String emailLookup);

    @Query("""
            select new in.srinithamizh.oxyvault.dto.UserProfile(
                u.id, u.firstName, u.lastName, u.username, u.email, u.role
            )
            from User u
            order by u.username
            """)
    Page<UserProfile> findAllUserProfiles(Pageable pageable);

    /**
     * Revokes all tokens issued to the user. Must be called inside a transaction.
     *
     * @return number of rows updated (0 if the user does not exist)
     */
    @Modifying
    @Query("update User u set u.tokenVersion = u.tokenVersion + 1, u.accountRevision = u.accountRevision + 1 where u.username = :username")
    int incrementTokenVersion(@Param("username") String username);
}
