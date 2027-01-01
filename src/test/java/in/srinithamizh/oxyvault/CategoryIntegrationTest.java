package in.srinithamizh.oxyvault;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CategoryIntegrationTest {

    private static final String PASSWORD = "Str0ng!Pass";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Autowired
    private in.srinithamizh.oxyvault.service.DefaultCategories defaults;

    private static String uniqueName() {
        return "user" + UUID.randomUUID().toString().substring(0, 8);
    }

    private String registerAndLogin(String username) throws Exception {
        String body = """
                {"firstName":"Test","lastName":"User","username":"%s","email":"%s@example.com","password":"%s"}
                """.formatted(username, username, PASSWORD);
        mockMvc.perform(post("/auth/register").header("X-OxyVault-Code", "TestOnly1234567890AB")
                        .contentType(APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated());

        String loginBody = """
                {"identifier":"%s","password":"%s"}
                """.formatted(username, PASSWORD);
        String response = mockMvc.perform(post("/auth/login").header("X-OxyVault-Code", "TestOnly1234567890AB").header("X-OxyVault-Client", "web")
                        .contentType(APPLICATION_JSON)
                        .content(loginBody))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie("oxyvault-session").getValue();
        return response;
    }

    @Test
    void userCanCreateListUpdateAndDeleteOwnCategories() throws Exception {
        String username = uniqueName();
        String token = registerAndLogin(username);

        String created = mockMvc.perform(post("/categories")
                        .header("Authorization", "Bearer " + token)
                        .contentType(APPLICATION_JSON)
                        .content("{\"name\":\" monthly UPI income \",\"type\":\"INCOME\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Monthly UPI Income"))
                .andExpect(jsonPath("$.type").value("INCOME"))
                .andExpect(jsonPath("$.userId").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        String categoryId = JsonPath.read(created, "$.id");

        mockMvc.perform(get("/categories").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(35))
                .andExpect(jsonPath("$[?(@.name == 'Monthly UPI Income')].id", org.hamcrest.Matchers.hasItem(categoryId)));

        mockMvc.perform(get("/categories")
                        .header("Authorization", "Bearer " + token)
                        .param("type", "EXPENSE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(24));

        String expenseCategory = mockMvc.perform(post("/categories")
                        .header("Authorization", "Bearer " + token)
                        .contentType(APPLICATION_JSON)
                        .content("{\"name\":\"Food\",\"type\":\"EXPENSE\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String expenseCategoryId = JsonPath.read(expenseCategory, "$.id");
        mockMvc.perform(get("/categories")
                        .header("Authorization", "Bearer " + token)
                        .param("type", "EXPENSE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(25))
                .andExpect(jsonPath("$[?(@.name == 'Food')].id", org.hamcrest.Matchers.hasItem(expenseCategoryId)));
        mockMvc.perform(delete("/categories/{categoryId}", expenseCategoryId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());

        mockMvc.perform(put("/categories/{categoryId}", categoryId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(APPLICATION_JSON)
                        .content("{\"name\":\"Rent\",\"type\":\"EXPENSE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Rent"))
                .andExpect(jsonPath("$.type").value("EXPENSE"));

        mockMvc.perform(delete("/categories/{categoryId}", categoryId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/categories").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(34))
                .andExpect(jsonPath("$[?(@.id == '" + categoryId + "')]").isEmpty());
    }

    @Test
    void usersCannotViewOrModifyAnotherUsersCategories() throws Exception {
        String ownerToken = registerAndLogin(uniqueName());
        String otherToken = registerAndLogin(uniqueName());
        String created = mockMvc.perform(post("/categories")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(APPLICATION_JSON)
                        .content("{\"name\":\"Rent\",\"type\":\"EXPENSE\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String categoryId = JsonPath.read(created, "$.id");

        mockMvc.perform(get("/categories").header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(34))
                .andExpect(jsonPath("$[?(@.id == '" + categoryId + "')]").isEmpty());

        mockMvc.perform(put("/categories/{categoryId}", categoryId)
                        .header("Authorization", "Bearer " + otherToken)
                        .contentType(APPLICATION_JSON)
                        .content("{\"name\":\"Updated\",\"type\":\"INCOME\"}"))
                .andExpect(status().isNotFound());

        mockMvc.perform(delete("/categories/{categoryId}", categoryId)
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void usersCanCustomizeDefaultsWithoutAffectingOthersOrRestoringDeletedRows() throws Exception {
        String auth = "Bearer " + registerAndLogin(uniqueName());
        String other = "Bearer " + registerAndLogin(uniqueName());
        var income = mockMvc.perform(get("/categories").param("type", "INCOME").header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(10))
                .andReturn().getResponse().getContentAsString();
        String salary = JsonPath.<java.util.List<String>>read(income, "$[?(@.name == 'Salary')].id").getFirst();
        String bonus = JsonPath.<java.util.List<String>>read(income, "$[?(@.name == 'Bonus')].id").getFirst();
        mockMvc.perform(put("/categories/{id}", salary).header("Authorization", auth)
                        .contentType(APPLICATION_JSON).content("""
                        {"name":"Paycheck","type":"INCOME"}
                        """)).andExpect(status().isOk());
        mockMvc.perform(delete("/categories/{id}", bonus).header("Authorization", auth))
                .andExpect(status().isNoContent());
        defaults.run(null);
        mockMvc.perform(get("/categories").header("Authorization", auth))
                .andExpect(jsonPath("$.length()").value(33))
                .andExpect(jsonPath("$[?(@.name == 'Paycheck')]").isNotEmpty())
                .andExpect(jsonPath("$[?(@.name == 'Salary')]").isEmpty())
                .andExpect(jsonPath("$[?(@.name == 'Bonus')]").isEmpty());
        mockMvc.perform(get("/categories").header("Authorization", other))
                .andExpect(jsonPath("$.length()").value(34))
                .andExpect(jsonPath("$[?(@.name == 'Salary')]").isNotEmpty())
                .andExpect(jsonPath("$[?(@.name == 'Bonus')]").isNotEmpty());
    }

    @Test
    void existingAccountsKeepMatchingIdsAndCustomCategories() throws Exception {
        String username = uniqueName();
        registerAndLogin(username);
        UUID owner = jdbc.queryForObject("select id from users where username=?", UUID.class, username);
        jdbc.update("delete from categories where user_id=?", owner);
        UUID salary = UUID.randomUUID();
        jdbc.update("insert into categories(id,user_id,type,name) values (?,?,'INCOME',' salary ')", salary, owner);
        jdbc.update("insert into categories(id,user_id,type,name) values (?,?,'EXPENSE','Salary')", UUID.randomUUID(), owner);
        jdbc.update("update users set categories_initialized=false where id=?", owner);
        defaults.run(null);
        defaults.run(null);
        org.junit.jupiter.api.Assertions.assertEquals(35, jdbc.queryForObject(
                "select count(*) from categories where user_id=?", Integer.class, owner));
        org.junit.jupiter.api.Assertions.assertEquals(" salary ", jdbc.queryForObject(
                "select name from categories where id=?", String.class, salary));
    }

    @Test
    void categoryEndpointsRequireAuthentication() throws Exception {
        mockMvc.perform(get("/categories")).andExpect(status().isUnauthorized());
    }
}
