package in.srinithamizh.oxyvault;

import in.srinithamizh.oxyvault.enums.Role;
import in.srinithamizh.oxyvault.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.UUID;

import static org.hamcrest.Matchers.hasItem;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end tests of registration, login and logout against an in-memory H2 database.
 * <p>
 * The database is shared by every test in the run, so each test uses its own unique username.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthIntegrationTest {

    @Test
    void rejectsMissingAndIncorrectSecurityCodesBeforeProcessing() throws Exception {
        for (String path : java.util.List.of("/auth/login", "/auth/register", "/auth/reset-password")) {
            mockMvc.perform(post(path).header("X-OxyVault-Client", "web")).andExpect(status().isForbidden());
            mockMvc.perform(post(path).header("X-OxyVault-Client", "web").header("X-OxyVault-Code", "wrong"))
                    .andExpect(status().isForbidden());
        }
        mockMvc.perform(get("/auth/validate-username").param("username", "alice")).andExpect(status().isForbidden());
    }

    private ResultActions recovery(String path, String body) throws Exception {
        return mockMvc.perform(post("/auth/" + path).header("X-OxyVault-Code", "TestOnly1234567890AB")
                .header("X-OxyVault-Client", "web").contentType(APPLICATION_JSON).content(body));
    }

    @Test
    void sharedCodeResetRevokesSessions() throws Exception {
        String username = uniqueName();
        register("Alice", "Example", username, PASSWORD).andExpect(status().isCreated());
        String token = loginAndGetToken(username, PASSWORD);
        String email = username + "@example.com";
        String body = """
                {"email":"%s","password":"New!Pass123"}
                """.formatted(email);
        recovery("reset-password", body.replace(email, "unknown@example.com")).andExpect(status().isBadRequest());
        recovery("reset-password", body.replace("New!Pass123", "weak")).andExpect(status().isBadRequest());
        recovery("reset-password", body).andExpect(status().isNoContent());
        recovery("reset-password", body).andExpect(status().isBadRequest());
        mockMvc.perform(get("/profile").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
        attemptLogin(username, PASSWORD).andExpect(status().isUnauthorized());
        attemptLogin(username, "New!Pass123").andExpect(status().isOk());
    }

    private static final String PASSWORD = "Str0ng!Pass";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Test
    void storesEncryptedIdentityAndReturnsDecryptedProfile() throws Exception {
        String username = uniqueName();
        register("Alice", "Example", username, PASSWORD).andExpect(status().isCreated());
        var row = jdbc.queryForMap("select * from users where username = ?", username);
        for (String column : java.util.List.of("first_name", "last_name", "email")) {
            org.junit.jupiter.api.Assertions.assertTrue(row.get(column).toString().startsWith("ov1:"));
        }
        var principal = userRepository.findSessionPrincipal(username).orElseThrow();
        org.junit.jupiter.api.Assertions.assertNull(principal.getPassword());
        org.junit.jupiter.api.Assertions.assertNull(principal.getEmail());
        org.junit.jupiter.api.Assertions.assertNull(principal.getFirstName());
        org.junit.jupiter.api.Assertions.assertNull(principal.getLastName());
        var profile = userRepository.findAllUserProfiles(org.springframework.data.domain.Pageable.unpaged())
                .stream().filter(u -> username.equals(u.username())).findFirst().orElseThrow();
        org.junit.jupiter.api.Assertions.assertEquals("Alice Example", profile.name());
        org.junit.jupiter.api.Assertions.assertEquals(username + "@example.com", profile.email());
        attemptLogin(username + "@EXAMPLE.COM", PASSWORD).andExpect(status().isOk());
    }

    private static String uniqueName() {
        return "user" + UUID.randomUUID().toString().substring(0, 8);
    }

    private ResultActions register(String firstName, String lastName, String username, String password) throws Exception {
        String body = """
                {"firstName":"%s","lastName":"%s","username":"%s","email":"%s@example.com","password":"%s"}
                """.formatted(firstName, lastName, username, username, password);

        return mockMvc.perform(post("/auth/register").header("X-OxyVault-Code", "TestOnly1234567890AB").contentType(APPLICATION_JSON).content(body));
    }

    private ResultActions attemptLogin(String identifier, String password) throws Exception {
        String body = """
                {"identifier":"%s","password":"%s"}
                """.formatted(identifier, password);

        return mockMvc.perform(post("/auth/login").header("X-OxyVault-Code", "TestOnly1234567890AB").header("X-OxyVault-Client", "web").contentType(APPLICATION_JSON).content(body));
    }

    private String loginAndGetToken(String identifier, String password) throws Exception {
        String response = attemptLogin(identifier, password)
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie("oxyvault-session").getValue();
        return response;
    }

    // Regression: tokenVersion used to be unique, and the builder inserted null, so registration failed.
    @Test
    void twoUsersCanRegister() throws Exception {
        register(uniqueName(), uniqueName(), uniqueName(), PASSWORD).andExpect(status().isCreated());
        register(uniqueName(), uniqueName(), uniqueName(), PASSWORD).andExpect(status().isCreated());
    }

    @Test
    void duplicateRegistrationIsConflict() throws Exception {

        String firstname = uniqueName();
        String lastname = uniqueName();
        String username = uniqueName();

        register(firstname, lastname, username, PASSWORD).andExpect(status().isCreated());
        register(firstname, lastname, username, PASSWORD).andExpect(status().isConflict());
    }

    // Regression: validation errors used to come back as 500.
    @Test
    void invalidRegistrationIsBadRequestWithFieldErrors() throws Exception {
        register("ab", "ab", "ab", "weak")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.username").exists())
                .andExpect(jsonPath("$.errors.password").exists());
    }

    @Test
    void loginCanIncludeSessionProfileWithoutExposingCredentials() throws Exception {
        String username = uniqueName();
        register("Alice", "Example", username, PASSWORD).andExpect(status().isCreated());
        jdbc.update("update users set theme_mode='dark', accent='rose', account_revision=8 where username=?", username);
        mockMvc.perform(post("/auth/login").param("includeProfile", "true")
                .header("X-OxyVault-Code", "TestOnly1234567890AB").header("X-OxyVault-Client", "web")
                .contentType(APPLICATION_JSON).content("""
                        {"identifier":"%s","password":"%s"}
                        """.formatted(username, PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(username))
                .andExpect(jsonPath("$.name").value("Alice Example"))
                .andExpect(jsonPath("$.mode").value("dark"))
                .andExpect(jsonPath("$.accent").value("rose"))
                .andExpect(jsonPath("$.revision").value("0.8"))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.accessToken").doesNotExist());
    }

    @Test
    void loginWithUsernameReturnsEmptyBody() throws Exception {
        String firstname = uniqueName();
        String lastname = uniqueName();
        String username = uniqueName();
        register(firstname, lastname, username, PASSWORD).andExpect(status().isCreated());

        attemptLogin(username, PASSWORD)
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(""));
    }

    // Regression: emails are stored lower-cased, but login used to compare the identifier as typed.
    @Test
    void loginWithEmailIsCaseInsensitive() throws Exception {
        String firstname = uniqueName();
        String lastname = uniqueName();
        String username = uniqueName();
        register(firstname, lastname, username, PASSWORD).andExpect(status().isCreated());

        attemptLogin((username + "@example.com").toUpperCase(), PASSWORD)
                .andExpect(status().isOk());
    }

    // Regression: bad credentials used to come back as 500.
    @Test
    void wrongPasswordIsUnauthorized() throws Exception {
        String firstname = uniqueName();
        String lastname = uniqueName();
        String username = uniqueName();
        register(firstname, lastname, username, PASSWORD).andExpect(status().isCreated());

        attemptLogin(username, "Wrong!Pass1").andExpect(status().isUnauthorized());
    }

    @Test
    void unknownUserIsUnauthorized() throws Exception {
        attemptLogin(uniqueName(), PASSWORD).andExpect(status().isUnauthorized());
    }

    // Regression: a stale token in the header used to make public endpoints return 401.
    @Test
    void staleTokenDoesNotBlockLogin() throws Exception {
        String firstname = uniqueName();
        String lastname = uniqueName();
        String username = uniqueName();
        register(firstname, lastname, username, PASSWORD).andExpect(status().isCreated());

        mockMvc.perform(post("/auth/login").header("X-OxyVault-Code", "TestOnly1234567890AB").header("X-OxyVault-Client", "web")
                        .header("Authorization", "Bearer not-a-valid-token")
                        .contentType(APPLICATION_JSON)
                        .content("{\"identifier\":\"" + username + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk());
    }

    // Regression: unauthenticated requests used to get 403 instead of 401.
    @Test
    void protectedEndpointWithoutTokenIsUnauthorized() throws Exception {
        mockMvc.perform(post("/auth/logout")).andExpect(status().isUnauthorized());
    }

    @Test
    void userListRequiresAdminRole() throws Exception {
        String username = uniqueName();
        register(uniqueName(), uniqueName(), username, PASSWORD).andExpect(status().isCreated());
        String token = loginAndGetToken(username, PASSWORD);

        mockMvc.perform(get("/admin/users").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminUserListIsPagedAndDoesNotExposeCredentials() throws Exception {
        String username = uniqueName();
        register(uniqueName(), uniqueName(), username, PASSWORD).andExpect(status().isCreated());
        var user = userRepository.findByUsername(username).orElseThrow();
        user.setRole(Role.ADMIN);
        userRepository.save(user);
        String token = loginAndGetToken(username, PASSWORD);

        mockMvc.perform(get("/admin/users?page=0&size=1000")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].username").value(hasItem(username)))
                .andExpect(jsonPath("$.page.size").value(100))
                .andExpect(jsonPath("$.content[0].password").doesNotExist())
                .andExpect(jsonPath("$.content[0].tokenVersion").doesNotExist());
    }

    @Test
    void adminCanUpdateUserRoleAndRoleTakesEffectForExistingToken() throws Exception {
        String adminUsername = uniqueName();
        register(uniqueName(), uniqueName(), adminUsername, PASSWORD).andExpect(status().isCreated());
        var admin = userRepository.findByUsername(adminUsername).orElseThrow();
        admin.setRole(Role.ADMIN);
        userRepository.save(admin);
        String adminToken = loginAndGetToken(adminUsername, PASSWORD);

        String targetUsername = uniqueName();
        register(uniqueName(), uniqueName(), targetUsername, PASSWORD).andExpect(status().isCreated());
        var target = userRepository.findByUsername(targetUsername).orElseThrow();
        String targetToken = loginAndGetToken(targetUsername, PASSWORD);
        long beforeRoleChange = userRepository.findById(admin.getId()).orElseThrow().getAccountRevision();
        org.junit.jupiter.api.Assertions.assertTrue(beforeRoleChange > 0, "registration should notify admins");

        mockMvc.perform(patch("/admin/users/{userId}/role", target.getId())
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(APPLICATION_JSON)
                        .content("{\"role\":\"ADMIN\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andExpect(jsonPath("$.username").value(targetUsername));

        org.junit.jupiter.api.Assertions.assertEquals(beforeRoleChange + 1,
                userRepository.findById(admin.getId()).orElseThrow().getAccountRevision());
        org.junit.jupiter.api.Assertions.assertEquals(2,
                userRepository.findById(target.getId()).orElseThrow().getAccountRevision());
        mockMvc.perform(get("/admin/users")
                        .header("Authorization", "Bearer " + targetToken))
                .andExpect(status().isOk());
    }

    @Test
    void regularUserCannotUpdateRoles() throws Exception {
        String username = uniqueName();
        register(uniqueName(), uniqueName(), username, PASSWORD).andExpect(status().isCreated());
        String token = loginAndGetToken(username, PASSWORD);
        var target = userRepository.findByUsername(username).orElseThrow();

        mockMvc.perform(patch("/admin/users/{userId}/role", target.getId())
                        .header("Authorization", "Bearer " + token)
                        .contentType(APPLICATION_JSON)
                        .content("{\"role\":\"ADMIN\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void roleUpdateForUnknownUserReturnsNotFound() throws Exception {
        String username = uniqueName();
        register(uniqueName(), uniqueName(), username, PASSWORD).andExpect(status().isCreated());
        var admin = userRepository.findByUsername(username).orElseThrow();
        admin.setRole(Role.ADMIN);
        userRepository.save(admin);
        String token = loginAndGetToken(username, PASSWORD);

        mockMvc.perform(patch("/admin/users/{userId}/role", UUID.randomUUID())
                        .header("Authorization", "Bearer " + token)
                        .contentType(APPLICATION_JSON)
                        .content("{\"role\":\"USER\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void invalidTokenOnProtectedEndpointIsUnauthorized() throws Exception {
        mockMvc.perform(post("/auth/logout").header("Authorization", "Bearer not-a-valid-token"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void logoutRevokesToken() throws Exception {
        String firstname = uniqueName();
        String lastname = uniqueName();
        String username = uniqueName();
        register(firstname, lastname, username, PASSWORD).andExpect(status().isCreated());
        String token = loginAndGetToken(username, PASSWORD);

        mockMvc.perform(post("/auth/logout").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        // The same token must no longer be accepted.
        mockMvc.perform(post("/auth/logout").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void newLoginAfterLogoutGivesWorkingToken() throws Exception {
        String firstname = uniqueName();
        String lastname = uniqueName();
        String username = uniqueName();
        register(firstname, lastname, username, PASSWORD).andExpect(status().isCreated());
        String oldToken = loginAndGetToken(username, PASSWORD);

        mockMvc.perform(post("/auth/logout").header("Authorization", "Bearer " + oldToken))
                .andExpect(status().isOk());

        String newToken = loginAndGetToken(username, PASSWORD);

        mockMvc.perform(post("/auth/logout").header("Authorization", "Bearer " + newToken))
                .andExpect(status().isOk());
    }

    @Test
    void browserSessionRequiresCsrfHeaderAndRevokesOnLogout() throws Exception {
        String name = uniqueName();
        register("Jane", "Smith", name, PASSWORD).andExpect(status().isCreated());
        mockMvc.perform(post("/auth/login").header("X-OxyVault-Code", "TestOnly1234567890AB")).andExpect(status().isForbidden());
        var response = attemptLogin(name, PASSWORD).andExpect(status().isOk()).andReturn().getResponse();
        var cookie = response.getCookie("oxyvault-session");
        org.junit.jupiter.api.Assertions.assertTrue(cookie.isHttpOnly());
        org.junit.jupiter.api.Assertions.assertTrue(response.getHeader("Set-Cookie").contains("SameSite=Strict"));
        mockMvc.perform(get("/profile").cookie(cookie)).andExpect(status().isOk());
        mockMvc.perform(get("/profile").cookie(cookie).header("X-OxyVault-User", "another"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/auth/logout").cookie(cookie)).andExpect(status().isForbidden());
        mockMvc.perform(post("/auth/logout").cookie(cookie).header("X-OxyVault-Client", "web")
                .header("Origin", "https://untrusted.example")).andExpect(status().isForbidden());
        var logout = mockMvc.perform(post("/auth/logout").cookie(cookie).header("X-OxyVault-Client", "web"))
                .andExpect(status().isOk()).andReturn().getResponse();
        org.junit.jupiter.api.Assertions.assertEquals(0, logout.getCookie("oxyvault-session").getMaxAge());
        mockMvc.perform(get("/profile").cookie(cookie)).andExpect(status().isUnauthorized());
    }
}
