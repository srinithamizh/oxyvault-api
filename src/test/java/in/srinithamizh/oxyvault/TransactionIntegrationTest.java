package in.srinithamizh.oxyvault;

import in.srinithamizh.oxyvault.service.AccountSubscriptions;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TransactionIntegrationTest {

    private static final String PASSWORD = "Str0ng!Pass";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AccountSubscriptions changes;

    @Test
    void onlyCommittedChangesForTheSignedInOwnerWakeWaitingDevices() throws Exception {
        String token = registerAndLogin(uniqueName());
        String other = registerAndLogin(uniqueName());
        var waiting = mockMvc.perform(get("/finance/changes").param("since", "0.1")
                        .header("Authorization", "Bearer " + token))
                .andExpect(request().asyncStarted())
                .andReturn();
        var secondDevice = mockMvc.perform(get("/finance/changes").param("since", "0.1")
                        .header("Authorization", "Bearer " + token))
                .andExpect(request().asyncStarted()).andReturn();
        createSource(other);
        mockMvc.perform(delete("/sources/" + UUID.randomUUID()).header("Authorization", "Bearer " + token))
                .andExpect(status().is4xxClientError());
        changes.checkChanges();
        assertThrows(IllegalStateException.class, () -> waiting.getAsyncResult(5));
        createSource(token);
        changes.checkChanges();
        mockMvc.perform(asyncDispatch(secondDevice))
                .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value("1.1"));
        mockMvc.perform(asyncDispatch(waiting))
                .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value("1.1"));
    }

    @Test
    void returningDeviceGetsLatestRevisionWithoutWaitingForAnotherWrite() throws Exception {
        String username = uniqueName();
        String laptop = registerAndLogin(username);
        var before = mockMvc.perform(get("/changes").header("Authorization", "Bearer " + laptop))
                .andExpect(request().asyncStarted()).andReturn();
        mockMvc.perform(asyncDispatch(before)).andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value("0.1"));
        String mobile = loginDevice(username);
        createSource(mobile);
        var after = mockMvc.perform(get("/changes").header("Authorization", "Bearer " + laptop))
                .andExpect(request().asyncStarted()).andReturn();
        mockMvc.perform(asyncDispatch(after)).andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value("1.2"));
    }

    @Test
    void appearanceChangesMergeAndNotifyOnlyTheOwner() throws Exception {
        String token = "Bearer " + registerAndLogin(uniqueName());
        String other = "Bearer " + registerAndLogin(uniqueName());
        var waiting = mockMvc.perform(get("/changes").param("since", "0.1").header("Authorization", token))
                .andExpect(request().asyncStarted()).andReturn();
        mockMvc.perform(patch("/profile/appearance").header("Authorization", token)
                        .contentType(APPLICATION_JSON).content("{\"mode\":\"dark\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(patch("/profile/appearance").header("Authorization", token)
                        .contentType(APPLICATION_JSON).content("{\"accent\":\"blue\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mode").value("dark"));
        mockMvc.perform(patch("/profile/appearance").header("Authorization", token)
                        .contentType(APPLICATION_JSON).content("{\"mode\":\"invalid\"}"))
                .andExpect(status().isBadRequest());
        changes.checkChanges();
        mockMvc.perform(asyncDispatch(waiting)).andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value("0.3"));
        mockMvc.perform(get("/profile/appearance").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.accent").value("blue"));
        mockMvc.perform(get("/profile/appearance").header("Authorization", other))
                .andExpect(status().isOk()).andExpect(jsonPath("$.accent").doesNotExist());
    }

    @Autowired
    private in.srinithamizh.oxyvault.controller.AccountSocket socket;

    @Test
    void socketAuthenticatesBeforeSendingOwnerRevisionsAndClosesOnLogout() throws Exception {
        var session = org.mockito.Mockito.mock(org.springframework.web.socket.WebSocketSession.class);
        org.mockito.Mockito.when(session.getId()).thenReturn("test-session");
        org.mockito.Mockito.when(session.isOpen()).thenReturn(true);
        socket.afterConnectionEstablished(session);
        socket.handleMessage(session, new org.springframework.web.socket.TextMessage("invalid"));
        org.mockito.Mockito.verify(session).close(org.mockito.ArgumentMatchers.argThat(status -> status.getCode() == 4401));
        org.mockito.Mockito.verify(session, org.mockito.Mockito.never()).sendMessage(org.mockito.ArgumentMatchers.any());

        String token = registerAndLogin(uniqueName());
        socket.afterConnectionEstablished(session);
        socket.handleMessage(session, new org.springframework.web.socket.TextMessage(token));
        createSource(registerAndLogin(uniqueName()));
        changes.checkChanges();
        org.mockito.Mockito.verify(session).sendMessage(new org.springframework.web.socket.TextMessage("0.1"));
        createSource(token);
        changes.checkChanges();
        changes.checkChanges();
        org.mockito.Mockito.verify(session).sendMessage(new org.springframework.web.socket.TextMessage("1.1"));
        mockMvc.perform(post("/auth/logout").header("Authorization", "Bearer " + token))
                .andExpect(status().is2xxSuccessful());
        changes.checkChanges();
        org.mockito.Mockito.verify(session, org.mockito.Mockito.times(2)).close(
                org.mockito.ArgumentMatchers.argThat(status -> status.getCode() == 4401));
        socket.afterConnectionClosed(session, org.springframework.web.socket.CloseStatus.NORMAL);
    }

    @Test
    void auditLogsArePrivateReadOnlyAndIncludeFailedSignInsWithoutCredentials() throws Exception {
        String name = uniqueName();
        String owner = "Bearer " + registerAndLogin(name);
        String other = "Bearer " + registerAndLogin(uniqueName());
        mockMvc.perform(get("/audit-logs")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/auth/login").header("X-OxyVault-Code", "TestOnly1234567890AB").header("X-OxyVault-Client", "web").contentType(APPLICATION_JSON)
                .content("{\"identifier\":\"" + name + "\",\"password\":\"Wrong!Pass123\"}"))
                .andExpect(status().isUnauthorized());
        String response = mockMvc.perform(get("/audit-logs").header("Authorization", owner)
                        .param("area", "SECURITY").param("size", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.page.totalElements").value(3))
                .andExpect(jsonPath("$.content[0].action").value("Failed sign-in attempt"))
                .andExpect(jsonPath("$.content[0].actor").value("Unknown"))
                .andExpect(jsonPath("$.content[1].action").value("Signed in"))
                .andExpect(jsonPath("$.content[1].ownerId").doesNotExist())
                .andExpect(jsonPath("$.content[1].actorId").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        org.junit.jupiter.api.Assertions.assertFalse(response.contains("Wrong!Pass123") || response.contains(PASSWORD));
        mockMvc.perform(get("/audit-logs").header("Authorization", owner).param("page","1").param("size","2"))
                .andExpect(jsonPath("$.content[0].action").value("Account registered"));
        mockMvc.perform(get("/audit-logs").header("Authorization", other))
                .andExpect(jsonPath("$.page.totalElements").value(2));
        mockMvc.perform(get("/audit-logs").header("Authorization", owner).param("size","101"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(delete("/audit-logs").header("Authorization", owner))
                .andExpect(status().isMethodNotAllowed());
    }

    private static String uniqueName() {
        return "user" + UUID.randomUUID().toString().substring(0, 8);
    }

    private String registerAndLogin(String username) throws Exception {
        mockMvc.perform(post("/auth/register").header("X-OxyVault-Code", "TestOnly1234567890AB")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"firstName":"Test","lastName":"User","username":"%s",
                                 "email":"%s@example.com","password":"%s"}
                                """.formatted(username, username, PASSWORD)))
                .andExpect(status().isCreated());

        return loginDevice(username);
    }

    private String loginDevice(String username) throws Exception {
        return mockMvc.perform(post("/auth/login").header("X-OxyVault-Code", "TestOnly1234567890AB").header("X-OxyVault-Client", "web")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"identifier":"%s","password":"%s"}
                                """.formatted(username, PASSWORD)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie("oxyvault-session").getValue();
    }

    @Test
    void userCanCreateAndListTransactionsWithEntityReferencesAndAdditionalInfo() throws Exception {
        String token = registerAndLogin(uniqueName());
        String sourceId = createSource(token);
        String paymentId = createPayment(token);
        String categoryId = createCategory(token);

        mockMvc.perform(get("/transactions").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.page.size").value(25))
                .andExpect(jsonPath("$.page.number").value(0));

        String response = mockMvc.perform(post("/transactions")
                        .header("Authorization", "Bearer " + token)
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"description":" Lunch ","amount":250.50,"sourceId":"%s",
                                 "paymentId":"%s","categoryId":"%s","currency":"INR",
                                 "additionalInfo":"Merchant: Cafe; receipt: 42"}
                                """.formatted(sourceId, paymentId, categoryId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.description").value("Lunch"))
                .andExpect(jsonPath("$.amount").value(250.50))
                .andExpect(jsonPath("$.sourceId").value(sourceId))
                .andExpect(jsonPath("$.paymentId").value(paymentId))
                .andExpect(jsonPath("$.categoryId").value(categoryId))
                .andExpect(jsonPath("$.currency").value("INR"))
                .andExpect(jsonPath("$.additionalInfo").value("Merchant: Cafe; receipt: 42"))
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.updatedAt").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        String transactionId = JsonPath.read(response, "$.id");

        mockMvc.perform(get("/transactions").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(transactionId))
                .andExpect(jsonPath("$.page.totalElements").value(1));

        mockMvc.perform(delete("/transactions/{transactionId}", transactionId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/transactions").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty());
        String logs = mockMvc.perform(get("/audit-logs").param("area", "FINANCE")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.page.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].action").value("Deleted transaction"))
                .andExpect(jsonPath("$.content[0].targetId").value(transactionId))
                .andExpect(jsonPath("$.content[1].action").value("Created transaction"))
                .andExpect(jsonPath("$.content[1].actor").value("You"))
                .andReturn().getResponse().getContentAsString();
        org.junit.jupiter.api.Assertions.assertFalse(logs.contains("Merchant: Cafe"));
    }

    @Test
    void transactionsArePagedByNewestCreatedAtAndCanBeFiltered() throws Exception {
        String token = registerAndLogin(uniqueName());
        String sourceId = createSource(token, "10000");
        String paymentId = createPayment(token);
        String categoryId = createCategory(token);
        String firstTransaction = createTransaction(token, sourceId, paymentId, categoryId);
        String firstId = JsonPath.read(firstTransaction, "$.id");
        String firstCreatedAt = JsonPath.read(firstTransaction, "$.createdAt");
        for (int i = 0; i < 25; i++) {
            createTransaction(token, sourceId, paymentId, categoryId);
        }

        mockMvc.perform(get("/transactions").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(25))
                .andExpect(jsonPath("$.page.size").value(25))
                .andExpect(jsonPath("$.totalIncome").value(0))
                .andExpect(jsonPath("$.totalExpense").value(6513))
                .andExpect(jsonPath("$.page.totalElements").value(26))
                .andExpect(jsonPath("$.page.totalPages").value(2))
                .andExpect(jsonPath("$.page.number").value(0));

        mockMvc.perform(get("/transactions")
                        .header("Authorization", "Bearer " + token)
                        .param("page", "1")
                        .param("size", "25"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.totalIncome").value(0))
                .andExpect(jsonPath("$.totalExpense").value(6513))
                .andExpect(jsonPath("$.firstTransactionAt").value(firstCreatedAt))
                .andExpect(jsonPath("$.page.number").value(1));

        mockMvc.perform(get("/transactions")
                        .header("Authorization", "Bearer " + token)
                        .param("sourceId", sourceId)
                        .param("paymentId", paymentId)
                        .param("categoryId", categoryId)
                        .param("type", "EXPENSE")
                        .param("from", firstCreatedAt)
                        .param("to", firstCreatedAt)
                        .param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.totalIncome").value(0))
                .andExpect(jsonPath("$.totalExpense").value(250.5))
                .andExpect(jsonPath("$.firstTransactionAt").value(firstCreatedAt))
                .andExpect(jsonPath("$.lastTransactionAt").value(firstCreatedAt))
                .andExpect(jsonPath("$.content[0].id").value(firstId))
                .andExpect(jsonPath("$.page.totalElements").value(1));
    }

    @Test
    void typeFilterAppliesBeforePaginationAndCombinesWithCategory() throws Exception {
        String token = registerAndLogin(uniqueName());
        String source = createSource(token);
        String payment = createPayment(token);
        String expense = createCategory(token);
        String income = createCategory(token, "INCOME");
        createTransaction(token, source, payment, income, "600");
        createTransaction(token, source, payment, expense, "10");
        String auth = "Bearer " + token;
        mockMvc.perform(get("/transactions").header("Authorization", auth).param("size", "1"))
                .andExpect(jsonPath("$.totalIncome").value(600))
                .andExpect(jsonPath("$.totalExpense").value(10));
        mockMvc.perform(get("/transactions").header("Authorization", auth).param("type", "INCOME").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(1))
                .andExpect(jsonPath("$.totalIncome").value(600))
                .andExpect(jsonPath("$.totalExpense").value(0))
                .andExpect(jsonPath("$.content[0].categoryId").value(income));
        mockMvc.perform(get("/transactions").header("Authorization", auth)
                        .param("type", "EXPENSE").param("categoryId", income))
                .andExpect(jsonPath("$.totalIncome").value(0))
                .andExpect(jsonPath("$.totalExpense").value(0))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content").isEmpty());
        mockMvc.perform(get("/transactions").header("Authorization", auth).param("type", "OTHER"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void transactionPaginationRejectsInvalidPageSizeAndDateRange() throws Exception {
        String token = registerAndLogin(uniqueName());

        mockMvc.perform(get("/transactions")
                        .header("Authorization", "Bearer " + token)
                        .param("size", "101"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/transactions")
                        .header("Authorization", "Bearer " + token)
                        .param("from", "2026-10-22T00:00:00Z")
                        .param("to", "2026-10-21T00:00:00Z"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void transactionCreateUpdateAndDeleteKeepSourceBalanceConsistent() throws Exception {
        String token = registerAndLogin(uniqueName());
        String sourceId = createSource(token, "500");
        String paymentId = createPayment(token);
        String expenseCategoryId = createCategory(token, "EXPENSE");
        String incomeCategoryId = createCategory(token, "INCOME");

        String transactionResponse = createTransaction(token, sourceId, paymentId, expenseCategoryId, "200");
        String transactionId = JsonPath.read(transactionResponse, "$.id");
        assertSourceBalance(token, 300);

        mockMvc.perform(put("/transactions/{transactionId}", transactionId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"description":"Reduced expense","amount":150,"sourceId":"%s",
                                 "paymentId":"%s","categoryId":"%s","currency":"INR"}
                                """.formatted(sourceId, paymentId, expenseCategoryId)))
                .andExpect(status().isOk());
        assertSourceBalance(token, 350);

        mockMvc.perform(put("/transactions/{transactionId}", transactionId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"description":"Increased expense","amount":250,"sourceId":"%s",
                                 "paymentId":"%s","categoryId":"%s","currency":"INR"}
                                """.formatted(sourceId, paymentId, expenseCategoryId)))
                .andExpect(status().isOk());
        assertSourceBalance(token, 250);

        String exactBalanceTransaction = createTransaction(
                token, sourceId, paymentId, expenseCategoryId, "250"
        );
        String exactBalanceTransactionId = JsonPath.read(exactBalanceTransaction, "$.id");
        assertSourceBalance(token, 0);

        mockMvc.perform(put("/categories/{categoryId}", expenseCategoryId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(APPLICATION_JSON)
                        .content("{\"name\":\"Food EXPENSE\",\"type\":\"INCOME\"}"))
                .andExpect(status().isConflict());

        mockMvc.perform(post("/transactions")
                        .header("Authorization", "Bearer " + token)
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"description":"Overspend","amount":1,"sourceId":"%s",
                                 "paymentId":"%s","categoryId":"%s","currency":"INR"}
                                """.formatted(sourceId, paymentId, expenseCategoryId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(
                        "Insufficient balance in the selected source to record this transaction."
                ));
        assertSourceBalance(token, 0);

        mockMvc.perform(put("/transactions/{transactionId}", transactionId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"description":"Refund","amount":50,"sourceId":"%s",
                                 "paymentId":"%s","categoryId":"%s","currency":"INR"}
                                """.formatted(sourceId, paymentId, incomeCategoryId)))
                .andExpect(status().isOk());
        assertSourceBalance(token, 300);

        mockMvc.perform(put("/transactions/{transactionId}", transactionId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"description":"Too large expense","amount":251,"sourceId":"%s",
                                 "paymentId":"%s","categoryId":"%s","currency":"INR"}
                                """.formatted(sourceId, paymentId, expenseCategoryId)))
                .andExpect(status().isConflict());
        assertSourceBalance(token, 300);

        mockMvc.perform(delete("/transactions/{transactionId}", transactionId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());
        assertSourceBalance(token, 250);
        mockMvc.perform(delete("/transactions/{transactionId}", exactBalanceTransactionId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());
        assertSourceBalance(token, 500);
    }

    @Test
    void transactionsRequireOwnedReferences() throws Exception {
        String ownerToken = registerAndLogin(uniqueName());
        String otherToken = registerAndLogin(uniqueName());
        String sourceId = createSource(ownerToken);
        String paymentId = createPayment(ownerToken);
        String categoryId = createCategory(ownerToken);

        mockMvc.perform(post("/transactions")
                        .header("Authorization", "Bearer " + otherToken)
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"description":"Lunch","amount":250.50,"sourceId":"%s",
                                 "paymentId":"%s","categoryId":"%s","currency":"INR"}
                                """.formatted(sourceId, paymentId, categoryId)))
                .andExpect(status().isNotFound());
    }

    @Test
    void cannotDeleteSourcePaymentOrCategoryUsedByTransaction() throws Exception {
        String token = registerAndLogin(uniqueName());
        String sourceId = createSource(token);
        String paymentId = createPayment(token);
        String categoryId = createCategory(token);

        String transactionResponse = mockMvc.perform(post("/transactions")
                        .header("Authorization", "Bearer " + token)
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"description":"Lunch","amount":250.50,"sourceId":"%s",
                                 "paymentId":"%s","categoryId":"%s","currency":"INR"}
                                """.formatted(sourceId, paymentId, categoryId)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String transactionId = JsonPath.read(transactionResponse, "$.id");

        mockMvc.perform(delete("/sources/{sourceId}", sourceId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(
                        "You can't delete this source because it is recorded in a transaction. "
                                + "Update the transaction and then delete this source."
                ));

        mockMvc.perform(delete("/payments/{paymentId}", paymentId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(
                        "You can't delete this payment method because it is recorded in a transaction. "
                                + "Update the transaction and then delete this payment method."
                ));

        mockMvc.perform(delete("/categories/{categoryId}", categoryId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(
                        "You can't delete this category because it is recorded in a transaction. "
                                + "Update the transaction and then delete this category."
                ));

        String replacementSourceId = createSource(token);
        String replacementPaymentId = createPayment(token);
        String replacementCategoryId = createCategory(token);
        mockMvc.perform(put("/transactions/{transactionId}", transactionId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"description":"Lunch","amount":250.50,"sourceId":"%s",
                                 "paymentId":"%s","categoryId":"%s","currency":"INR"}
                                """.formatted(replacementSourceId, replacementPaymentId, replacementCategoryId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceId").value(replacementSourceId))
                .andExpect(jsonPath("$.paymentId").value(replacementPaymentId))
                .andExpect(jsonPath("$.categoryId").value(replacementCategoryId));

        mockMvc.perform(delete("/sources/{sourceId}", sourceId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());
        mockMvc.perform(delete("/payments/{paymentId}", paymentId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());
        mockMvc.perform(delete("/categories/{categoryId}", categoryId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());
    }

    @Test
    void transactionEndpointsRequireAuthentication() throws Exception {
        mockMvc.perform(get("/transactions")).andExpect(status().isUnauthorized());
    }

    @Test
    void usersCannotDeleteAnotherUsersTransaction() throws Exception {
        String ownerToken = registerAndLogin(uniqueName());
        String otherToken = registerAndLogin(uniqueName());
        String sourceId = createSource(ownerToken);
        String paymentId = createPayment(ownerToken);
        String categoryId = createCategory(ownerToken);
        String response = mockMvc.perform(post("/transactions")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"description":"Lunch","amount":250.50,"sourceId":"%s",
                                 "paymentId":"%s","categoryId":"%s","currency":"INR"}
                                """.formatted(sourceId, paymentId, categoryId)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String transactionId = JsonPath.read(response, "$.id");

        mockMvc.perform(delete("/transactions/{transactionId}", transactionId)
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void dashboardIncludesAllDailyTotalsButOnlyFiveRecentEntriesForTheOwner() throws Exception {
        String token = registerAndLogin(uniqueName());
        String source = createSource(token);
        String payment = createPayment(token);
        String expense = createCategory(token);
        for (int i = 0; i < 5; i++) {
            createTransaction(token, source, payment, expense, "10.25");
        }
        createTransaction(token, source, payment, createCategory(token, "INCOME"), "300");
        mockMvc.perform(get(java.net.URI.create("/dashboard?timeZone=Asia%2FCalcutta")).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days[-1].income").value(300))
                .andExpect(jsonPath("$.days[-1].expense").value(51.25))
                .andExpect(jsonPath("$.summary.income").value(300))
                .andExpect(jsonPath("$.summary.expense").value(51.25))
                .andExpect(jsonPath("$.summary.saved").value(248.75))
                .andExpect(jsonPath("$.summary.savingsRate").value(82.9))
                .andExpect(jsonPath("$.categories.length()").value(1))
                .andExpect(jsonPath("$.categories[0].amount").value(51.25))
                .andExpect(jsonPath("$.recent.length()").value(5))
                .andExpect(jsonPath("$.recent[0].description").value("Transaction"))
                .andExpect(jsonPath("$.recent[4].description").value("Transaction"))
                .andExpect(jsonPath("$.recent[0].type").value("INCOME"));
        mockMvc.perform(get("/dashboard").header("Authorization", "Bearer " + registerAndLogin(uniqueName())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recent").isEmpty())
                .andExpect(jsonPath("$.categories").isEmpty());
        mockMvc.perform(get("/dashboard").param("timeZone", "invalid").header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"RD", "CHIT", "FD"})
    void savingsPostsOnlyConfirmedAmountsAndReturnsPrincipalPlusInterest(String kind) throws Exception {
        String token = registerAndLogin(uniqueName());
        String auth = "Bearer " + token;
        String source = createSource(token);
        String method = createPayment(token);
        String body = """
                {"direction":"DEBIT","kind":"%s","name":"Savings","provider":"Test","principal":100,
                "frequency":"DAILY","contributionCount":2,"maturityDate":"2025-02-01",
                "expectedInterest":20,"movement":%s}
                """.formatted(kind, movement(source, method));
        String result = mockMvc.perform(post("/loans").header("Authorization", auth).contentType(APPLICATION_JSON)
                .content(body)).andExpect(status().isOk())
                .andExpect(jsonPath("$.maturityDate").value(switch (kind) {
                    case "RD" -> "2025-01-03";
                    case "FD" -> "2025-02-01";
                    default -> "2025-03-01";
                })).andReturn().getResponse().getContentAsString();
        String url = "/loans/" + JsonPath.read(result, "$.id") + "/payments";
        assertSourceBalance(token, 900);
        String payout = """
                {"payout":true,%s,"movement":%s}
                """.formatted(kind.equals("CHIT") ? "\"receivedAmount\":268" : "\"interest\":18", movement(source, method));
        mockMvc.perform(post(url).header("Authorization", auth).contentType(APPLICATION_JSON)
                .content(payout)).andExpect(status().isConflict());
        String contribution = """
                {"contributionNumber":2,"principal":150,"movement":%s}
                """.formatted(movement(source, method).replace("2025-01-01", "2025-01-02"));
        mockMvc.perform(post(url).header("Authorization", auth).contentType(APPLICATION_JSON).content(contribution))
                .andExpect(kind.equals("FD") ? status().isConflict() : status().isOk());
        assertSourceBalance(token, kind.equals("FD") ? 900 : kind.equals("RD") ? 800 : 750);
        if (!kind.equals("CHIT")) {
            mockMvc.perform(post(url).header("Authorization", auth).contentType(APPLICATION_JSON)
                    .content(payout.replace("2025-01-01", "2025-01-02"))).andExpect(status().isConflict());
        }
        String payoutDate = switch (kind) {
            case "RD" -> "2025-01-03";
            case "FD" -> "2025-02-01";
            default -> "2025-01-02";
        };
        mockMvc.perform(post(url).header("Authorization", auth).contentType(APPLICATION_JSON)
                .content(payout.replace("2025-01-01", payoutDate))).andExpect(status().isOk())
                .andExpect(jsonPath("$.outstanding").value(0));
        assertSourceBalance(token, 1018);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"95.50,-4.50", "100,0", "120,20"})
    void chitChartsFullCashReceiptAndKeepsSignedReturnOnPayment(double received, double difference) throws Exception {
        String token = registerAndLogin(uniqueName());
        String auth = "Bearer " + token;
        String source = createSource(token);
        String method = createPayment(token);
        String body = """
                {"direction":"DEBIT","kind":"CHIT","name":"Chit","provider":"Test","principal":100,
                 "contributionCount":1,"movement":%s}
                """.formatted(movement(source, method));
        String result = mockMvc.perform(post("/loans").header("Authorization", auth).contentType(APPLICATION_JSON)
                .content(body)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String url = "/loans/" + JsonPath.read(result, "$.id") + "/payments";
        String movement = movement(source, method).replace("2025-01-01",
                java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).toString());
        mockMvc.perform(post(url).header("Authorization", auth).contentType(APPLICATION_JSON)
                .content("{\"payout\":true,\"movement\":" + movement + "}")).andExpect(status().isBadRequest());
        mockMvc.perform(post(url).header("Authorization", auth).contentType(APPLICATION_JSON)
                .content("{\"payout\":true,\"receivedAmount\":" + received + ",\"movement\":" + movement + "}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.payments[0].interest").value(difference))
                .andExpect(jsonPath("$.outstanding").value(0));
        assertSourceBalance(token, 900 + received);
        mockMvc.perform(get("/dashboard").param("timeZone", "Asia/Kolkata").header("Authorization", auth))
                .andExpect(jsonPath("$.recent[0].amount").value(received))
                .andExpect(jsonPath("$.recent[0].loanInterest").value(difference))
                .andExpect(jsonPath("$.days[-1].income").value(received))
                .andExpect(jsonPath("$.days[-1].expense").value(0))
                .andExpect(jsonPath("$.categories").isEmpty());
    }

    private String movement(String source, String payment) {
        return """
                {"requestId":"%s","sourceId":"%s","paymentId":"%s","date":"2025-01-01","timeZone":"Asia/Kolkata"}
                """.formatted(UUID.randomUUID(), source, payment);
    }

    @Test
    void emiSchedulePostsExactlyOnceAndSettles() throws Exception {
        String token = registerAndLogin(uniqueName());
        String auth = "Bearer " + token;
        String source = createSource(token, "10000");
        String payment = createPayment(token);
        String body = """
                {"direction":"CREDIT","name":"Personal loan","provider":"HDFC","principal":100000,
                 "months":12,"annualRate":10.88,"firstDue":"2025-02-28","movement":%s}
                """.formatted(movement(source, payment));
        String result = mockMvc.perform(post("/loans").header("Authorization", auth).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.installments.length()").value(12))
                .andExpect(jsonPath("$.emi").value(8832.57))
                .andExpect(jsonPath("$.installments[0].interest").value(906.67))
                .andReturn().getResponse().getContentAsString();
        String url = "/loans/" + JsonPath.read(result, "$.id") + "/payments";
        mockMvc.perform(post("/loans").header("Authorization", auth).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
        assertSourceBalance(token, 110000);
        String first = "{\"installmentNumber\":1,\"movement\":" + movement(source, payment) + "}";
        mockMvc.perform(post(url).header("Authorization", "Bearer " + registerAndLogin(uniqueName()))
                .contentType(APPLICATION_JSON).content(first)).andExpect(status().isNotFound());
        for (int n = 1; n <= 12; n++) {
            String request = n == 1 ? first : "{\"installmentNumber\":" + n + ",\"movement\":" + movement(source, payment) + "}";
            mockMvc.perform(post(url).header("Authorization", auth).contentType(APPLICATION_JSON).content(request))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.payments.length()").value(n));
            if (n == 1) {
                mockMvc.perform(post(url).header("Authorization", auth).contentType(APPLICATION_JSON).content(first))
                        .andExpect(status().isOk());
                assertSourceBalance(token, 101167.43);
            }
        }
        mockMvc.perform(get("/loans").header("Authorization", auth)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].settledOn").value("2025-01-01"))
                .andExpect(jsonPath("$[0].outstanding").value(0));
        mockMvc.perform(get("/transactions").header("Authorization", auth))
                .andExpect(jsonPath("$.page.totalElements").value(13));
        mockMvc.perform(delete("/transactions/" + JsonPath.read(result, "$.openingTransactionId"))
                .header("Authorization", auth)).andExpect(status().isConflict());
    }

    @Test
    void lendingSupportsPartialRecoveryAndRollsBackOverdraft() throws Exception {
        String token = registerAndLogin(uniqueName());
        String auth = "Bearer " + token;
        String source = createSource(token);
        String method = createPayment(token);
        String body = """
                {"direction":"DEBIT","name":"Books","provider":"Sam","principal":500,"movement":%s}
                """.formatted(movement(source, method));
        mockMvc.perform(post("/loans").header("Authorization", auth).contentType(APPLICATION_JSON)
                .content(body.replace("500,", "5000,"))).andExpect(status().isConflict());
        mockMvc.perform(get("/loans").header("Authorization", auth)).andExpect(jsonPath("$").isEmpty());
        String result = mockMvc.perform(post("/loans").header("Authorization", auth).contentType(APPLICATION_JSON)
                .content(body)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertSourceBalance(token, 500);
        mockMvc.perform(post("/loans/" + JsonPath.read(result, "$.id") + "/payments")
                .header("Authorization", auth).contentType(APPLICATION_JSON)
                .content("{\"principal\":100,\"interest\":10,\"movement\":" + movement(source, method) + "}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outstanding").value(400));
        assertSourceBalance(token, 610);
    }

    @Autowired
    private in.srinithamizh.oxyvault.schedule.PostingWorker worker;

    private String schedule(String token, String source, String fields) throws Exception {
        var now = java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC).withNano(0);
        return mockMvc.perform(post("/schedules").header("Authorization", "Bearer " + token)
                .contentType(APPLICATION_JSON).content("""
                {"name":"Scheduled test","startDate":"%s","localTime":"%s","timeZone":"UTC",
                 "sourceId":"%s","everyN":2,"weekdays":0,%s}
                """.formatted(now.toLocalDate(), now.toLocalTime(), source, fields)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    @Test
    void failedScheduleBlocksUntilSkippedAndPreservesNextRun() throws Exception {
        String token = registerAndLogin(uniqueName());
        String auth = "Bearer " + token;
        String source = createSource(token);
        String result = schedule(token, source, """
                "action":"EXPENSE","amount":1001,"frequency":"DAILY","categoryId":"%s"
                """.formatted(createCategory(token)));
        String id = JsonPath.read(result, "$.id");
        String run = JsonPath.read(result, "$.runId");
        var due = java.time.Instant.parse(JsonPath.read(result, "$.nextRun"));
        worker.tick(due);
        worker.tick(due);
        assertSourceBalance(token, 1000);
        mockMvc.perform(get("/transactions").header("Authorization", auth)).andExpect(status().is(423));
        mockMvc.perform(get("/schedules/notifications").header("Authorization", auth))
                .andExpect(jsonPath("$.failures[0].failure").value("Insufficient account balance."));
        String path = "/schedules/" + id + "/resolve";
        String body = "{\"decision\":\"SKIP\",\"runId\":\"" + run + "\"}";
        mockMvc.perform(post(path).header("Authorization", auth).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
        mockMvc.perform(post(path).header("Authorization", auth).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isConflict());
        mockMvc.perform(get("/schedules").header("Authorization", auth))
                .andExpect(jsonPath("$.active[0].nextRun").value(due.plusSeconds(172800).toString()))
                .andExpect(jsonPath("$.history[0].outcome").value("SKIPPED"))
                .andExpect(jsonPath("$.history.length()").value(2));
        mockMvc.perform(get("/transactions").header("Authorization", auth)).andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(0));
    }

    @Test
    void dueEntriesPostOnceAndUpdateLinkedBalances() throws Exception {
        String token = registerAndLogin(uniqueName());
        String auth = "Bearer " + token;
        String source = createSource(token);
        String loan = mockMvc.perform(post("/loans").header("Authorization", auth).contentType(APPLICATION_JSON)
                .content("""
                {"direction":"DEBIT","name":"Books","provider":"Sam","principal":500,"movement":%s}
                """.formatted(movement(source, createPayment(token))))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String loanId = JsonPath.read(loan, "$.id");
        schedule(token, source, """
                "action":"REPAYMENT","amount":500,"interest":10,"frequency":"ONCE","loanId":"%s"
                """.formatted(loanId));
        schedule(token, source, """
                "action":"INCOME","amount":100,"frequency":"ONCE","categoryId":"%s"
                """.formatted(createCategory(token, "INCOME")));
        worker.tick(java.time.Instant.now());
        worker.tick(java.time.Instant.now());
        assertSourceBalance(token, 1110);
        mockMvc.perform(get("/loans").header("Authorization", auth)).andExpect(jsonPath("$[0].outstanding").value(0));
        mockMvc.perform(get("/schedules").header("Authorization", auth))
                .andExpect(jsonPath("$.active").isEmpty()).andExpect(jsonPath("$.history.length()").value(2));
    }

    @Test
    void retryWithAnotherAccountOnlyPostsOnce() throws Exception {
        String token = registerAndLogin(uniqueName());
        String auth = "Bearer " + token;
        String cash = createSource(token);
        String bank = mockMvc.perform(post("/sources").header("Authorization", auth).contentType(APPLICATION_JSON)
                .content("""
                        {"type":"bank","name":"Bank","accountType":"savings","lastFour":"4582","balance":2000}
                        """)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String method = mockMvc.perform(post("/payments").header("Authorization", auth).contentType(APPLICATION_JSON)
                .content("{\"name\":\"UPI\"}")).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String result = schedule(token, cash, """
                "action":"EXPENSE","amount":1200,"frequency":"ONCE","categoryId":"%s"
                """.formatted(createCategory(token)));
        String id = JsonPath.read(result, "$.id");
        String run = JsonPath.read(result, "$.runId");
        String source = JsonPath.read(bank, "$.id");
        String payment = JsonPath.read(method, "$.id");
        worker.tick(java.time.Instant.now());
        String path = "/schedules/" + id + "/resolve";
        String body = """
                {"decision":"RETRY","runId":"%s","sourceId":"%s","paymentId":"%s"}
                """.formatted(run, source, payment);
        mockMvc.perform(post(path).header("Authorization", "Bearer " + registerAndLogin(uniqueName()))
                .contentType(APPLICATION_JSON).content(body)).andExpect(status().isNotFound());
        mockMvc.perform(post(path).header("Authorization", auth).contentType(APPLICATION_JSON)
                .content("{\"decision\":\"RETRY\",\"runId\":\"" + run + "\",\"sourceId\":\"" + cash + "\"}"))
                .andExpect(status().isConflict());
        mockMvc.perform(get("/transactions").header("Authorization", auth)).andExpect(status().is(423));
        mockMvc.perform(post(path).header("Authorization", auth).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
        mockMvc.perform(post(path).header("Authorization", auth).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isConflict());
        mockMvc.perform(get("/transactions").header("Authorization", auth))
                .andExpect(jsonPath("$.page.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].sourceId").value(source))
                .andExpect(jsonPath("$.content[0].paymentId").value(payment));
        mockMvc.perform(get("/schedules").header("Authorization", auth))
                .andExpect(jsonPath("$.history[0].outcome").value("RETRIED"));
    }

    @Test
    void scheduledDepositContributionAndPayoutSettleOnce() throws Exception {
        String token = registerAndLogin(uniqueName());
        String auth = "Bearer " + token;
        String source = createSource(token);
        String loan = mockMvc.perform(post("/loans").header("Authorization", auth).contentType(APPLICATION_JSON)
                .content("""
                {"direction":"DEBIT","kind":"RD","name":"Savings","provider":"Bank","principal":100,
                "frequency":"MONTHLY","contributionCount":2,"movement":%s}
                """.formatted(movement(source, createPayment(token))))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(loan, "$.id");
        schedule(token, source, """
                "action":"CONTRIBUTION","frequency":"MONTHLY","loanId":"%s"
                """.formatted(id));
        mockMvc.perform(get("/availability").header("Authorization",auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.netWorth.investments").value(100))
                .andExpect(jsonPath("$.netWorth.total").value(1000))
                .andExpect(jsonPath("$.forecast.upcoming[0].kind").value("INVESTMENT"))
                .andExpect(jsonPath("$.forecast.upcoming[0].amount").value(100))
                .andExpect(jsonPath("$.scheduled").value(100))
                .andExpect(jsonPath("$.unpriced").value(0))
                .andExpect(jsonPath("$.available").value(800));
        worker.tick(java.time.Instant.now());
        assertSourceBalance(token, 800);
        schedule(token, source, """
                "action":"PAYOUT","frequency":"ONCE","interest":25,"loanId":"%s"
                """.formatted(id));
        worker.tick(java.time.Instant.now());
        assertSourceBalance(token, 1025);
        mockMvc.perform(get("/schedules").header("Authorization", auth)).andExpect(jsonPath("$.active").isEmpty());
    }

    @Test
    void automaticEmiAdvancesOnManualPaymentAndStopsAtSettlement() throws Exception {
        String token = registerAndLogin(uniqueName());
        String auth = "Bearer " + token;
        String source = createSource(token);
        String method = createPayment(token);
        var today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"));
        String movement = movement(source, method).replace("2025-01-01", today.toString());
        String body = """
                {"direction":"CREDIT","name":"Test EMI","provider":"Bank","principal":500,"months":2,
                 "annualRate":0,"firstDue":"%s","movement":%s}
                """.formatted(today.plusDays(1), movement);
        var result = mockMvc.perform(post("/loans").header("Authorization", auth).contentType(APPLICATION_JSON)
                .content(body)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(result, "$.id");
        mockMvc.perform(post("/loans").header("Authorization", auth).contentType(APPLICATION_JSON)
                .content(body)).andExpect(status().isOk());
        String automatic = mockMvc.perform(get("/schedules").header("Authorization", auth))
                .andExpect(jsonPath("$.active.length()").value(1))
                .andExpect(jsonPath("$.active[0].automatic").value(true))
                .andExpect(jsonPath("$.active[0].plan.amount").value(250))
                .andExpect(jsonPath("$.active[0].dueDate").value(today.plusDays(1).toString()))
                .andReturn().getResponse().getContentAsString();
        mockMvc.perform(get("/availability?timeZone=Asia/Kolkata").header("Authorization",auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.installments").value(today.plusDays(1).getMonth()==today.getMonth() ? 250 : 0))
                .andExpect(jsonPath("$.scheduled").value(0));
        String scheduleId = JsonPath.read(automatic, "$.active[0].id");
        String run = JsonPath.read(automatic, "$.active[0].runId");
        String edit = """
                {"runId":"%s","plan":{"name":"Test EMI","action":"REPAYMENT","loanId":"%s","sourceId":"%s",
                 "startDate":"%s","timeZone":"Asia/Kolkata","localTime":"12:30","frequency":"MONTHLY",
                 "everyN":1,"weekdays":0}}
                """.formatted(run, id, source, today.plusDays(2));
        mockMvc.perform(put("/schedules/" + scheduleId).header("Authorization", auth)
                .contentType(APPLICATION_JSON).content(edit)).andExpect(status().isOk())
                .andExpect(jsonPath("$.automatic").value(true)).andExpect(jsonPath("$.plan.amount").value(250))
                .andExpect(jsonPath("$.dueDate").value(today.plusDays(2).toString()));
        for (int step = 1; step <= 2; step++) {
            mockMvc.perform(post("/loans/" + id + "/payments").header("Authorization", auth)
                    .contentType(APPLICATION_JSON).content("""
                    {"installmentNumber":%d,"movement":%s}
                    """.formatted(step, movement(source, method).replace("2025-01-01", today.toString()))))
                    .andExpect(status().isOk());
            mockMvc.perform(get("/schedules").header("Authorization", auth))
                    .andExpect(jsonPath("$.active.length()").value(2 - step));
        }
        assertSourceBalance(token, 1000);
    }

    @Test
    void automaticRdPostsOnceAndChitRequiresActualAmount() throws Exception {
        String token = registerAndLogin(uniqueName());
        String auth = "Bearer " + token;
        String source = createSource(token);
        String method = createPayment(token);
        var today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"));
        for (String kind : java.util.List.of("RD", "CHIT")) {
            var start = today.minusMonths(1);
            // Use daily RD and a calendar month for the chit.
            if (kind.equals("RD")) start = today.minusDays(1);
            else if (!start.plusMonths(1).equals(today)) continue;
            String body = """
                    {"direction":"DEBIT","kind":"%s","name":"Savings","provider":"Bank","principal":100,
                     "frequency":"DAILY","contributionCount":2,"movement":%s}
                    """.formatted(kind, movement(source, method).replace("2025-01-01", start.toString()));
            mockMvc.perform(post("/loans").header("Authorization", auth).contentType(APPLICATION_JSON)
                    .content(body)).andExpect(status().isOk());
            var due = today.atTime(9, 0).atZone(java.time.ZoneId.of("Asia/Kolkata")).toInstant();
            worker.tick(due);
            worker.tick(due);
            if (kind.equals("CHIT")) {
                var pending = mockMvc.perform(get("/schedules/notifications").header("Authorization", auth))
                        .andExpect(jsonPath("$.failures.length()").value(1)).andReturn().getResponse().getContentAsString();
                String id = JsonPath.read(pending, "$.failures[0].id");
                String run = JsonPath.read(pending, "$.failures[0].runId");
                mockMvc.perform(post("/schedules/" + id + "/resolve").header("Authorization", auth)
                        .contentType(APPLICATION_JSON).content("""
                        {"decision":"RETRY","runId":"%s","sourceId":"%s","amount":75}
                        """.formatted(run, source))).andExpect(status().isOk());
            }
            assertSourceBalance(token, kind.equals("RD") ? 800 : 625);
            mockMvc.perform(get("/schedules").header("Authorization", auth)).andExpect(jsonPath("$.active").isEmpty());
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"MF", "SIP"})
    void fundsTrackContributionsAndActualRedemptionSeparatelyFromLoans(String kind) throws Exception {
        String token = registerAndLogin(uniqueName());
        String auth = "Bearer " + token;
        String source = createSource(token);
        String method = createPayment(token);
        boolean sip = kind.equals("SIP");
        String body = """
                {"direction":"DEBIT","kind":"%s","name":"Fund","provider":"Test","principal":100,
                 %s"movement":%s}
                """.formatted(kind, sip ? "\"frequency\":\"MONTHLY\",\"contributionCount\":2," : "", movement(source, method));
        var result = mockMvc.perform(post("/investments").header("Authorization", auth)
                .contentType(APPLICATION_JSON).content(body)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(result, "$.id");
        String url = "/investments/" + id + "/payments";
        mockMvc.perform(get("/investments").header("Authorization", auth)).andExpect(jsonPath("$[0].kind").value(kind));
        mockMvc.perform(get("/loans").header("Authorization", auth)).andExpect(jsonPath("$").isEmpty());
        mockMvc.perform(get("/investments").header("Authorization", "Bearer " + registerAndLogin(uniqueName())))
                .andExpect(jsonPath("$").isEmpty());
        if (sip) {
            mockMvc.perform(post(url).header("Authorization", auth).contentType(APPLICATION_JSON)
                    .content("{\"contributionNumber\":2,\"movement\":" + movement(source, method) + "}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.principal").value(200));
        }
        String receipt = "{\"payout\":true,\"receivedAmount\":150,\"movement\":" + movement(source, method) + "}";
        mockMvc.perform(post(url).header("Authorization", auth).contentType(APPLICATION_JSON).content(receipt))
                .andExpect(status().isOk()).andExpect(jsonPath("$.payments[-1].interest").value(sip ? -50 : 50))
                .andExpect(jsonPath("$.outstanding").value(0));
        assertSourceBalance(token, sip ? 950 : 1050);
        mockMvc.perform(get("/transactions").header("Authorization", auth))
                .andExpect(jsonPath("$.content[0].investmentKind").value(kind))
                .andExpect(jsonPath("$.totalIncome").value(150));
    }

    @Test
    void editKeepsScheduleIdAndHistoryAndRejectsStaleUpdates() throws Exception {
        String token = registerAndLogin(uniqueName());
        String auth = "Bearer " + token;
        String source = createSource(token);
        String category = createCategory(token);
        String result = schedule(token, source, """
                "action":"EXPENSE","amount":25,"frequency":"DAILY","categoryId":"%s"
                """.formatted(category));
        String id = JsonPath.read(result, "$.id");
        var now = java.time.Instant.now();
        worker.tick(now);
        assertSourceBalance(token, 975);
        var list = mockMvc.perform(get("/schedules").header("Authorization", auth))
                .andReturn().getResponse().getContentAsString();
        String run = JsonPath.read(list, "$.active[0].runId");
        String body = """
                {"runId":"%s","plan":{"name":"Updated","action":"EXPENSE","amount":75,"sourceId":"%s",
                "categoryId":"%s","startDate":"%s","localTime":"09:30","timeZone":"UTC",
                "frequency":"MONTHLY","everyN":1,"weekdays":0}}
                """.formatted(run, source, category, java.time.LocalDate.now(java.time.ZoneOffset.UTC).plusDays(3));
        String path = "/schedules/" + id;
        mockMvc.perform(put(path).header("Authorization", "Bearer " + registerAndLogin(uniqueName()))
                .contentType(APPLICATION_JSON).content(body)).andExpect(status().isNotFound());
        mockMvc.perform(put(path).header("Authorization", auth).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.plan.name").value("Updated"));
        mockMvc.perform(put(path).header("Authorization", auth).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isConflict());
        mockMvc.perform(get("/schedules").header("Authorization", auth))
                .andExpect(jsonPath("$.active.length()").value(1))
                .andExpect(jsonPath("$.history[0].outcome").value("EDITED"))
                .andExpect(jsonPath("$.history[1].outcome").value("POSTED"));
        worker.tick(now.plusSeconds(2 * 86400));
        assertSourceBalance(token, 975);
        worker.tick(now.plusSeconds(4 * 86400));
        assertSourceBalance(token, 900);
    }

    private String createSource(String token) throws Exception {
        return createSource(token, "1000");
    }

    private String createSource(String token, String balance) throws Exception {
        String response = mockMvc.perform(post("/sources")
                        .header("Authorization", "Bearer " + token)
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"type":"cash","name":"Cash","balance":%s}
                                """.formatted(balance)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(response, "$.id");
    }

    @Test
    void cashRequiresCashAndCanCreateItsOwnMethod() throws Exception {
        String token = registerAndLogin(uniqueName());
        String auth = "Bearer " + token;
        String source = createSource(token);
        String category = createCategory(token);
        String request = """
                {"sourceId":"%s","categoryId":"%s","description":"Tea","currency":"INR","amount":10}
                """.formatted(source, category);
        String posted = mockMvc.perform(post("/transactions").header("Authorization", auth)
                .contentType(APPLICATION_JSON).content(request)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String cashId = JsonPath.read(posted, "$.paymentId");
        mockMvc.perform(get("/payments").header("Authorization", auth))
                .andExpect(jsonPath("$[0].name").value("Cash")).andExpect(jsonPath("$[0].id").value(cashId));
        String upi = mockMvc.perform(post("/payments").header("Authorization", auth)
                .contentType(APPLICATION_JSON).content("{\"name\":\"UPI\"}"))
                .andReturn().getResponse().getContentAsString();
        String invalid = request.replace("{", "{\"paymentId\":\"" + JsonPath.read(upi, "$.id") + "\",");
        mockMvc.perform(post("/transactions").header("Authorization", auth)
                .contentType(APPLICATION_JSON).content(invalid)).andExpect(status().isBadRequest());
        assertSourceBalance(token, 990);
        String bank = mockMvc.perform(post("/sources").header("Authorization", auth)
                .contentType(APPLICATION_JSON).content("{\"type\":\"bank\",\"name\":\"Bank\",\"balance\":100}"))
                .andReturn().getResponse().getContentAsString();
        mockMvc.perform(post("/transactions").header("Authorization", auth)
                .contentType(APPLICATION_JSON).content(invalid.replace(source, JsonPath.read(bank, "$.id").toString())))
                .andExpect(status().isCreated());
    }

    private String createPayment(String token) throws Exception {
        String response = mockMvc.perform(post("/payments")
                        .header("Authorization", "Bearer " + token)
                        .contentType(APPLICATION_JSON)
                        .content("{\"name\":\"Cash\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(response, "$.id");
    }

    private String createCategory(String token) throws Exception {
        return createCategory(token, "EXPENSE");
    }

    private String createCategory(String token, String type) throws Exception {
        String response = mockMvc.perform(post("/categories")
                        .header("Authorization", "Bearer " + token)
                        .contentType(APPLICATION_JSON)
                        .content("{\"name\":\"Food %s\",\"type\":\"%s\"}".formatted(type, type)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(response, "$.id");
    }

    private String createTransaction(
            String token,
            String sourceId,
            String paymentId,
            String categoryId,
            String amount
    ) throws Exception {
        return mockMvc.perform(post("/transactions")
                        .header("Authorization", "Bearer " + token)
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"description":"Transaction","amount":%s,"sourceId":"%s",
                                 "paymentId":"%s","categoryId":"%s","currency":"INR"}
                                """.formatted(amount, sourceId, paymentId, categoryId)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
    }

    private void assertSourceBalance(String token, double expectedBalance) throws Exception {
        mockMvc.perform(get("/sources").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].balance").value(expectedBalance));
    }

    private String createTransaction(String token, String sourceId, String paymentId, String categoryId)
            throws Exception {
        return mockMvc.perform(post("/transactions")
                        .header("Authorization", "Bearer " + token)
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"description":"Lunch","amount":250.50,"sourceId":"%s",
                                 "paymentId":"%s","categoryId":"%s","currency":"INR"}
                                """.formatted(sourceId, paymentId, categoryId)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    void importsAreAtomicOwnerScopedAndReplaySafe() throws Exception {
        String token = registerAndLogin(uniqueName());
        String source = createSource(token, "10");
        String income = createCategory(token, "INCOME");
        String expense = createCategory(token, "EXPENSE");
        String batch = """
                {"rows":[
                  {"date":"2025-06-01T00:00:00Z","type":"INCOME","description":"Salary","amount":"25.50","sourceId":"%s","categoryId":"%s"},
                  {"date":"2025-06-02T00:00:00Z","type":"EXPENSE","description":"Lunch","amount":"15","sourceId":"%s","categoryId":"%s"}
                ]}
                """.formatted(source, income, source, expense);
        importBatch(token, batch.replace("Lunch", "<script>")).andExpect(status().isBadRequest());
        importBatch(token, batch.replace("Lunch", "  =1+2")).andExpect(status().isBadRequest());
        importBatch(token, batch.replace("25.50", "25.555")).andExpect(status().isBadRequest());
        importBatch(token, batch.replace("EXPENSE", "INCOME")).andExpect(status().isConflict());
        importBatch(token, batch.replace("25.50", "1")).andExpect(status().isConflict());
        importBatch(token, batch.replace(expense, createCategory(registerAndLogin(uniqueName()))))
                .andExpect(status().isNotFound());
        assertSourceBalance(token, 10);
        importBatch(token, batch).andExpect(status().isCreated());
        importBatch(token, batch.replace("25.50", "25.5")).andExpect(status().isConflict());
        assertSourceBalance(token, 20.50);
        mockMvc.perform(get("/transactions").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.content[0].description").value("Lunch"));
        importBatch(token, " ".repeat(262145)).andExpect(status().is(413));
    }

    private org.springframework.test.web.servlet.ResultActions importBatch(String token, String data) throws Exception {
        return mockMvc.perform(post("/transactions/import").header("Authorization", "Bearer " + token)
                .contentType(APPLICATION_JSON).content(data));
    }

    @Test
    void statementsUseReportFiltersAndOnlyTheAuthenticatedOwnersRows() throws Exception {
        String token = registerAndLogin(uniqueName());
        String source = createSource(token, "10");
        String payment = createPayment(token);
        String income = createCategory(token, "INCOME");
        String expense = createCategory(token, "EXPENSE");
        createTransaction(token, source, payment, income, "123.45");
        createTransaction(token, source, payment, expense, "2.10");
        String path = "/transactions/statement";
        mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(path).header("Authorization", "Bearer " + token)
                        .param("type", "EXPENSE").param("sourceId", source).param("categoryId", expense)
                        .param("paymentId", payment).param("from", "2000-01-01T00:00:00Z")
                        .param("to", "2099-01-01T00:00:00Z"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rows.length()").value(1))
                .andExpect(jsonPath("$.revision").isString()).andExpect(jsonPath("$.hasMore").value(false))
                .andExpect(jsonPath("$.rows[0].amount").value("2.10"))
                .andExpect(jsonPath("$.rows[0].category").value("Food EXPENSE"))
                .andExpect(jsonPath("$.rows[0].source").value("Cash"));
        mockMvc.perform(get(path).header("Authorization", "Bearer " + token).param("to", "2000-01-01T00:00:00Z"))
                .andExpect(jsonPath("$.rows").isEmpty());
        mockMvc.perform(get(path).header("Authorization", "Bearer " + registerAndLogin(uniqueName())))
                .andExpect(jsonPath("$.rows").isEmpty());
    }

    @Test
    void dailyTotalsRespectLocalMidnightFiltersAndPageBoundaries() throws Exception {
        String token = registerAndLogin(uniqueName());
        String source = createSource(token, "10");
        String income = createCategory(token, "INCOME");
        String expense = createCategory(token, "EXPENSE");
        importBatch(token, """
                {"rows":[
                  {"date":"2025-06-01T18:29:59Z","type":"INCOME","description":"A","amount":"100","sourceId":"%1$s","categoryId":"%2$s"},
                  {"date":"2025-06-01T18:30:00Z","type":"INCOME","description":"B","amount":"25.50","sourceId":"%1$s","categoryId":"%2$s"},
                  {"date":"2025-06-02T12:00:00Z","type":"EXPENSE","description":"C","amount":"15","sourceId":"%1$s","categoryId":"%3$s"}
                ]}
                """.formatted(source, income, expense)).andExpect(status().isCreated());
        for (String page : new String[]{"0", "1"}) {
            mockMvc.perform(get("/transactions").header("Authorization", "Bearer " + token)
                            .param("timeZone", "Asia/Kolkata").param("size", "1").param("page", page))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.dailyTotals['2025-06-02'].income").value(25.5))
                    .andExpect(jsonPath("$.dailyTotals['2025-06-02'].expense").value(15))
                    .andExpect(jsonPath("$.dailyTotals['2025-06-01']").doesNotExist());
        }
        mockMvc.perform(get("/transactions").header("Authorization", "Bearer " + token)
                        .param("timeZone", "Asia/Kolkata").param("size", "1").param("type", "INCOME"))
                .andExpect(jsonPath("$.dailyTotals['2025-06-02'].expense").value(0));
        mockMvc.perform(get("/transactions").header("Authorization", "Bearer " + token)
                        .param("timeZone", "invalid"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void planOnlyPostsActualPaymentsAndSettlesOnce() throws Exception {
        String token = registerAndLogin(uniqueName());
        String auth = "Bearer " + token;
        String source = createSource(token);
        String category = createCategory(token);
        String plan = JsonPath.read(mockMvc.perform(post("/plans").header("Authorization", auth)
                .contentType(APPLICATION_JSON).content("{\"name\":\"Marriage\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        String path = "/plans/" + plan;
        String payment = """
                {"amount":100,"sourceId":"%s","categoryId":"%s"}
                """.formatted(source, category);
        String body = """
                {"title":"Catering","kind":"EXPENSE","dueDate":"2027-03-01","total":400,"advance":%s}
                """.formatted(payment);
        String item = JsonPath.read(mockMvc.perform(post(path + "/items").header("Authorization", auth)
                .contentType(APPLICATION_JSON).content(body)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
        assertSourceBalance(token, 900);
        int unpaid = java.time.YearMonth.now(java.time.ZoneOffset.UTC).isBefore(java.time.YearMonth.of(2027,3)) ? 0 : 300;
        mockMvc.perform(get("/availability").header("Authorization",auth))
                .andExpect(jsonPath("$.plans").value(unpaid))
                .andExpect(jsonPath("$.available").value(900-unpaid));
        mockMvc.perform(get("/plans").header("Authorization", auth)).andExpect(jsonPath("$[0].id").value(plan))
                .andExpect(jsonPath("$[0].expensePaid").value(100)).andExpect(jsonPath("$[0].toPay").value(300));
        mockMvc.perform(get(path).header("Authorization", "Bearer " + registerAndLogin(uniqueName())))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(path).header("Authorization", auth)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].remaining").value(300)).andExpect(jsonPath("$[0].entries.length()").value(1));
        mockMvc.perform(get("/transactions").header("Authorization", auth)).andExpect(jsonPath("$.totalExpense").value(100));
        String url = path + "/items/" + item + "/settle";
        String partial = payment.replace(":100,", ":100,\"expectedRemaining\":300,");
        mockMvc.perform(post(url).header("Authorization", auth).contentType(APPLICATION_JSON)
                .content(partial.replace(":100,", ":301,"))).andExpect(status().isBadRequest());
        mockMvc.perform(post(url).header("Authorization", auth).contentType(APPLICATION_JSON).content(partial))
                .andExpect(status().isNoContent());
        mockMvc.perform(post(url).header("Authorization", auth).contentType(APPLICATION_JSON).content(partial))
                .andExpect(status().isConflict());
        assertSourceBalance(token, 800);
        mockMvc.perform(get(path).header("Authorization", auth)).andExpect(jsonPath("$[0].remaining").value(200));
        String balance = payment.replace(":100,", ":200,");
        mockMvc.perform(post(url).header("Authorization", auth).contentType(APPLICATION_JSON).content(balance))
                .andExpect(status().isNoContent());
        mockMvc.perform(post(url).header("Authorization", auth).contentType(APPLICATION_JSON).content(balance))
                .andExpect(status().isConflict());
        assertSourceBalance(token, 600);
        mockMvc.perform(get("/transactions").header("Authorization", auth)).andExpect(jsonPath("$.totalExpense").value(400));
        mockMvc.perform(get(path).header("Authorization", auth)).andExpect(jsonPath("$[0].remaining").value(0))
                .andExpect(jsonPath("$[0].entries.length()").value(3));
        String income = createCategory(token, "INCOME");
        mockMvc.perform(post(path + "/items").header("Authorization", auth).contentType(APPLICATION_JSON)
                .content(body.replace("EXPENSE", "INCOME").replace(category, income))).andExpect(status().isCreated());
        mockMvc.perform(get("/plans").header("Authorization", auth))
                .andExpect(jsonPath("$[0].incomeReceived").value(100)).andExpect(jsonPath("$[0].toReceive").value(300))
                .andExpect(jsonPath("$[0].expensePaid").value(400)).andExpect(jsonPath("$[0].toPay").value(0));
        String base = path + "/items/" + item;
        mockMvc.perform(post(base + "/final-total").header("Authorization", auth).contentType(APPLICATION_JSON)
                .content("""
                        {"expectedTotal":400,"expectedPaid":400,"finalTotal":250}
                        """)).andExpect(status().isNoContent());
        assertSourceBalance(token, 700);
        mockMvc.perform(get(path).header("Authorization", auth)).andExpect(jsonPath("$[0].refundDue").value(150));
        String refund = payment.replace(category, income).replace(":100,", ":100,\"expectedRemaining\":150,");
        mockMvc.perform(post(base + "/refund").header("Authorization", auth).contentType(APPLICATION_JSON)
                .content(refund.replace(":100,", ":151,"))).andExpect(status().isBadRequest());
        mockMvc.perform(post(base + "/refund").header("Authorization", auth).contentType(APPLICATION_JSON)
                .content(refund)).andExpect(status().isNoContent());
        mockMvc.perform(post(base + "/refund").header("Authorization", auth).contentType(APPLICATION_JSON)
                .content(refund)).andExpect(status().isConflict());
        assertSourceBalance(token, 800);
        mockMvc.perform(get("/plans").header("Authorization", auth))
                .andExpect(jsonPath("$[0].expensePaid").value(300)).andExpect(jsonPath("$[0].toPay").value(0))
                .andExpect(jsonPath("$[0].toReceive").value(350));
        mockMvc.perform(get(path).header("Authorization", auth)).andExpect(jsonPath("$[0].refundDue").value(50))
                .andExpect(jsonPath("$[0].netPaid").value(300)).andExpect(jsonPath("$[0].remaining").value(0));
        mockMvc.perform(get(path).header("Authorization", auth))
                .andExpect(jsonPath("$[0].entries.length()").value(4))
                .andExpect(jsonPath("$[0].entries[0].kind").value("INCOME"))
                .andExpect(jsonPath("$[0].adjustments.length()").value(1))
                .andExpect(jsonPath("$[0].adjustments[0].previous").value(400))
                .andExpect(jsonPath("$[0].adjustments[0].revised").value(250))
                .andExpect(jsonPath("$[0].adjustments[0].createdAt").exists())
                .andExpect(jsonPath("$[1].adjustments").isEmpty());

    }
    @Test
    void onlyOwnerCanRenameAndDeletePlanAndPostedMoneyIsPreserved() throws Exception {
        var token = registerAndLogin(uniqueName());
        var auth = "Bearer " + token;
        var other = "Bearer " + registerAndLogin(uniqueName());
        String id = JsonPath.read(mockMvc.perform(post("/plans").header("Authorization", auth)
                .contentType(APPLICATION_JSON).content("{\"name\":\"Wedding\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        var path = "/plans/" + id;
        var item = """
                {"title":"Food","kind":"EXPENSE","total":300,"advance":{"amount":100,"sourceId":"%s","categoryId":"%s"}}
                """.formatted(createSource(token), createCategory(token));
        mockMvc.perform(post(path + "/items").header("Authorization", auth).contentType(APPLICATION_JSON)
                .content(item)).andExpect(status().isCreated());
        var rename = "{\"name\":\" Reception \"}";
        mockMvc.perform(put(path).header("Authorization", other).contentType(APPLICATION_JSON).content(rename))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete(path).header("Authorization", other)).andExpect(status().isNotFound());
        mockMvc.perform(put(path).header("Authorization", auth).contentType(APPLICATION_JSON).content(rename))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/plans").header("Authorization", auth)).andExpect(jsonPath("$[0].name").value("Reception"))
                .andExpect(jsonPath("$[0].toPay").value(200));
        String statusUrl = path + "/status";
        String complete = """
                {"expectedStatus":"ACTIVE","status":"COMPLETED"}
                """;
        mockMvc.perform(put(statusUrl).header("Authorization", other).contentType(APPLICATION_JSON).content(complete))
                .andExpect(status().isNotFound());
        String posted = JsonPath.read(mockMvc.perform(get("/transactions").header("Authorization", auth))
                .andReturn().getResponse().getContentAsString(), "$.content[0].id");
        for (String state : new String[]{"COMPLETED", "CANCELLED"}) {
            var change = complete.replace("COMPLETED", state);
            mockMvc.perform(put(statusUrl).header("Authorization", auth).contentType(APPLICATION_JSON).content(change))
                    .andExpect(status().isNoContent());
            mockMvc.perform(put(statusUrl).header("Authorization", auth).contentType(APPLICATION_JSON).content(change))
                    .andExpect(status().isConflict());
            mockMvc.perform(get("/plans").header("Authorization", auth)).andExpect(jsonPath("$[0].status").value(state))
                    .andExpect(jsonPath("$[0].closedAt").exists());
            mockMvc.perform(get(path).header("Authorization", auth)).andExpect(jsonPath("$[0].remaining").value(200));
            mockMvc.perform(post(path + "/items").header("Authorization", auth).contentType(APPLICATION_JSON).content(item))
                    .andExpect(status().isConflict());
            mockMvc.perform(delete("/transactions/" + posted).header("Authorization", auth)).andExpect(status().isConflict());
            assertSourceBalance(token, 900);
            mockMvc.perform(put(statusUrl).header("Authorization", auth).contentType(APPLICATION_JSON)
                    .content("{\"expectedStatus\":\"" + state + "\",\"status\":\"ACTIVE\"}"))
                    .andExpect(status().isNoContent());
            mockMvc.perform(get("/plans").header("Authorization", auth)).andExpect(jsonPath("$[0].status").value("ACTIVE"))
                    .andExpect(jsonPath("$[0].closedAt").doesNotExist());
        }
        mockMvc.perform(delete(path).header("Authorization", auth)).andExpect(status().isNoContent());
        mockMvc.perform(get(path).header("Authorization", auth)).andExpect(status().isNotFound());
        mockMvc.perform(get("/plans").header("Authorization", auth)).andExpect(jsonPath("$").isEmpty());
        mockMvc.perform(get("/transactions").header("Authorization", auth))
                .andExpect(jsonPath("$.content[0].additionalInfo").value("Expense plan: Reception"))
                .andExpect(jsonPath("$.totalExpense").value(100));
        assertSourceBalance(token, 900);
    }
    @Test
    void deletingRdRequiresConfirmationOfCurrentRunsAndKeepsPostedMoney() throws Exception {
        String token = registerAndLogin(uniqueName());
        String auth = "Bearer " + token;
        String source = createSource(token);
        String method = createPayment(token);
        var today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"));
        String body = """
                {"direction":"DEBIT","kind":"RD","name":"Savings","provider":"Bank","principal":100,
                 "frequency":"DAILY","contributionCount":2,"movement":%s}
                """.formatted(movement(source, method).replace("2025-01-01", today.toString()));
        String id = JsonPath.read(mockMvc.perform(post("/investments").header("Authorization", auth)
                .contentType(APPLICATION_JSON).content(body)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.id");
        String path = "/investments/" + id;
        mockMvc.perform(delete(path).header("Authorization", auth).contentType(APPLICATION_JSON)
                .content("{\"confirmed\":false,\"confirmedRuns\":[]}")).andExpect(status().isBadRequest());
        mockMvc.perform(delete(path).header("Authorization", auth).contentType(APPLICATION_JSON)
                .content("{\"confirmed\":true,\"confirmedRuns\":[]}")).andExpect(status().isConflict());
        String run = JsonPath.read(mockMvc.perform(get("/schedules").header("Authorization", auth))
                .andExpect(jsonPath("$.active[0].plan.loanId").value(id))
                .andReturn().getResponse().getContentAsString(), "$.active[0].runId");
        var confirmed = "{\"confirmed\":true,\"confirmedRuns\":[\"" + run + "\"]}";
        mockMvc.perform(delete(path).header("Authorization", "Bearer " + registerAndLogin(uniqueName()))
                .contentType(APPLICATION_JSON).content(confirmed)).andExpect(status().isNotFound());
        mockMvc.perform(delete(path).header("Authorization", auth).contentType(APPLICATION_JSON)
                .content(confirmed)).andExpect(status().isNoContent());
        worker.tick(java.time.Instant.now().plus(3, java.time.temporal.ChronoUnit.DAYS));
        mockMvc.perform(get("/investments").header("Authorization", auth)).andExpect(jsonPath("$").isEmpty());
        mockMvc.perform(get("/schedules").header("Authorization", auth)).andExpect(jsonPath("$.active").isEmpty())
                .andExpect(jsonPath("$.history[0].outcome").value("STOPPED"));
        assertSourceBalance(token, 900);
    }

    @Test
    void favoritesArePrivateVersionedTemplatesAndNeverMoveMoney() throws Exception {
        var token = registerAndLogin(uniqueName());
        var auth = "Bearer " + token;
        var other = "Bearer " + registerAndLogin(uniqueName());
        var input = """
                {"description":"Lunch","kind":"EXPENSE","sourceId":"%s","categoryId":"%s"}
                """.formatted(createSource(token), createCategory(token));
        mockMvc.perform(post("/favorites").header("Authorization", other).contentType(APPLICATION_JSON).content(input))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/favorites").header("Authorization", auth).contentType(APPLICATION_JSON)
                .content(input.replace("EXPENSE", "INCOME"))).andExpect(status().isBadRequest());
        String id = JsonPath.read(mockMvc.perform(post("/favorites").header("Authorization", auth)
                .contentType(APPLICATION_JSON).content(input)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(0)).andReturn().getResponse().getContentAsString(), "$.id");
        var path = "/favorites/" + id;
        mockMvc.perform(get("/favorites").header("Authorization", other)).andExpect(jsonPath("$").isEmpty());
        mockMvc.perform(delete(path).param("version", "0").header("Authorization", other)).andExpect(status().isNotFound());
        var update = input.replace("{", "{\"amount\":1250.50,");
        mockMvc.perform(put(path).param("version", "0").header("Authorization", auth).contentType(APPLICATION_JSON)
                .content(update)).andExpect(status().isNoContent());
        mockMvc.perform(get("/favorites").header("Authorization", auth)).andExpect(jsonPath("$[0].amount").value(1250.50))
                .andExpect(jsonPath("$[0].version").value(1));
        mockMvc.perform(delete(path).param("version", "0").header("Authorization", auth)).andExpect(status().isConflict());
        mockMvc.perform(delete(path).param("version", "1").header("Authorization", auth)).andExpect(status().isNoContent());
        mockMvc.perform(get("/favorites").header("Authorization", auth)).andExpect(jsonPath("$").isEmpty());
        mockMvc.perform(get("/transactions").header("Authorization", auth)).andExpect(jsonPath("$.content").isEmpty());
        assertSourceBalance(token, 1000);
    }

    @Test
    void transfersAreAtomicAndExcludedFromBudgets() throws Exception {
        var token = registerAndLogin(uniqueName());
        var auth = "Bearer " + token;
        var cash = createSource(token);
        String bank = JsonPath.read(mockMvc.perform(post("/sources").header("Authorization",auth)
                .contentType(APPLICATION_JSON).content("""
                {"type":"bank","name":"Bank","accountType":"savings","lastFour":"4582","balance":2000}
                """)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(),"$.id");
        var body = """
                {"requestId":"%s","originId":"%s","destinationId":"%s","amount":100}
                """.formatted(java.util.UUID.randomUUID(),cash,bank);
        for (int i=0;i<2;i++) mockMvc.perform(post("/transfers").header("Authorization",auth)
                .contentType(APPLICATION_JSON).content(body)).andExpect(status().isOk());
        mockMvc.perform(get("/transfers").header("Authorization",auth)).andExpect(jsonPath("$.length()").value(1));
        mockMvc.perform(get("/sources").header("Authorization",auth))
                .andExpect(jsonPath("$[0].balance").value(2100.0)).andExpect(jsonPath("$[1].balance").value(900.0));
        mockMvc.perform(get("/transactions?size=1").header("Authorization",auth))
                .andExpect(jsonPath("$.page.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].transfer.direction").value("TRANSFER_IN"))
                .andExpect(jsonPath("$.totalIncome").value(0)).andExpect(jsonPath("$.totalExpense").value(0));
        mockMvc.perform(get("/transactions?size=1&page=1").header("Authorization",auth))
                .andExpect(jsonPath("$.content[0].transfer.direction").value("TRANSFER_OUT"));
        mockMvc.perform(get("/transactions/statement").header("Authorization",auth))
                .andExpect(jsonPath("$.rows.length()").value(2))
                .andExpect(jsonPath("$.rows[0].type").value("TRANSFER_OUT"))
                .andExpect(jsonPath("$.rows[0].category").value("Transfer Out"))
                .andExpect(jsonPath("$.rows[1].category").value("Transfer In"))
                .andExpect(jsonPath("$.rows[1].type").value("TRANSFER_IN"));
        mockMvc.perform(get("/transactions/statement?sourceId="+cash).header("Authorization",auth))
                .andExpect(jsonPath("$.rows.length()").value(1))
                .andExpect(jsonPath("$.rows[0].type").value("TRANSFER_OUT"));
        mockMvc.perform(get("/transactions/statement?sourceId="+bank).header("Authorization",auth))
                .andExpect(jsonPath("$.rows.length()").value(1))
                .andExpect(jsonPath("$.rows[0].type").value("TRANSFER_IN"));
        mockMvc.perform(get("/transactions?type=EXPENSE").header("Authorization",auth))
                .andExpect(jsonPath("$.page.totalElements").value(0));
        var other = registerAndLogin(uniqueName());
        mockMvc.perform(post("/transfers").header("Authorization","Bearer "+other)
                .contentType(APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        var month = java.time.YearMonth.now(java.time.ZoneOffset.UTC);
        var category = createCategory(token);
        createTransaction(token,cash,createPayment(token),category,"80");
        for (var scope : new String[]{"null","\""+category+"\""}) {
            mockMvc.perform(put("/budgets").header("Authorization",auth).contentType(APPLICATION_JSON).content("""
                    {"month":"%s","amount":100,"categoryId":%s,"rollover":true}
                    """.formatted(month,scope))).andExpect(status().isOk());
        }
        mockMvc.perform(get("/budgets?month="+month).header("Authorization",auth)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2)).andExpect(jsonPath("$[0].spent").value(80.0));
        mockMvc.perform(get("/dashboard").header("Authorization",auth))
                .andExpect(jsonPath("$.budgetAlerts.length()").value(2))
                .andExpect(jsonPath("$.budgetAlerts[0].percent").value(80))
                .andExpect(jsonPath("$.budgetAlerts[0].remaining").value(20))
                .andExpect(jsonPath("$.budgetAlerts[0].previous").doesNotExist());
        mockMvc.perform(get("/budgets?month="+month.plusMonths(1)).header("Authorization",auth))
                .andExpect(jsonPath("$[1].carried").value(20.0));
        mockMvc.perform(get("/availability").header("Authorization",auth)).andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(2920.0));
    }

    @Test
    void savingsReserveLiquidFundsWithoutPostingTransactions() throws Exception {
        var token = registerAndLogin(uniqueName());
        var auth = "Bearer "+token;
        createSource(token);
        var details = """
                {"name":"Travel","target":1500,"deadline":"2030-06-01"}
                """;
        String id = JsonPath.read(mockMvc.perform(post("/savings-goals").header("Authorization",auth)
                .contentType(APPLICATION_JSON).content(details)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(),"$.id");
        var path = "/savings-goals/"+id;
        var add = """
                {"amount":600.50,"withdraw":false}
                """;
        var other = "Bearer "+registerAndLogin(uniqueName());
        mockMvc.perform(get(path+"/history").header("Authorization",other)).andExpect(status().isNotFound());
        mockMvc.perform(post(path+"/movements?version=0").header("Authorization",other)
                .contentType(APPLICATION_JSON).content(add)).andExpect(status().isNotFound());
        mockMvc.perform(post(path+"/movements?version=0").header("Authorization",auth)
                .contentType(APPLICATION_JSON).content(add)).andExpect(status().isOk())
                .andExpect(jsonPath("$.saved").value(600.5)).andExpect(jsonPath("$.version").value(1));
        for (int v=0;v<=1;v++) mockMvc.perform(post(path+"/movements?version="+v).header("Authorization",auth)
                .contentType(APPLICATION_JSON).content(add)).andExpect(status().isConflict());
        mockMvc.perform(get("/availability").header("Authorization",auth))
                .andExpect(jsonPath("$.netWorth.total").value(1000))
                .andExpect(jsonPath("$.available").value(399.5)).andExpect(jsonPath("$.savings").value(600.5));
        mockMvc.perform(get("/dashboard").header("Authorization",auth))
                .andExpect(jsonPath("$.summary.goal.name").value("Travel"))
                .andExpect(jsonPath("$.summary.goal.percent").value(40))
                .andExpect(jsonPath("$.summary.savingsRate").doesNotExist());
        assertSourceBalance(token,1000);
        mockMvc.perform(get("/transactions").header("Authorization",auth)).andExpect(jsonPath("$.page.totalElements").value(0));
        mockMvc.perform(post(path+"/archive?version=1").header("Authorization",auth)).andExpect(status().isConflict());
        mockMvc.perform(put(path+"?version=1").header("Authorization",auth).contentType(APPLICATION_JSON)
                .content(details.replace("1500","600.50"))).andExpect(status().isOk());
        mockMvc.perform(post(path+"/movements?version=2").header("Authorization",auth)
                .contentType(APPLICATION_JSON).content(add.replace("false","true"))).andExpect(status().isOk());
        mockMvc.perform(post(path+"/archive?version=3").header("Authorization",auth)).andExpect(status().isNoContent());
        mockMvc.perform(get(path+"/history").header("Authorization",auth)).andExpect(jsonPath("$.length()").value(2));
        mockMvc.perform(get("/savings-goals").header("Authorization",auth))
                .andExpect(jsonPath("$.reserved").value(0)).andExpect(jsonPath("$.goals[0].archived").value(true));
        mockMvc.perform(get("/availability").header("Authorization",auth)).andExpect(jsonPath("$.available").value(1000));
    }

    @Test
    void manualPostingDatesControlStatementMembershipAndSurviveUnrelatedEdits() throws Exception {
        String token = registerAndLogin(uniqueName());
        String auth = "Bearer " + token;
        var payload = """
                {"description":"Travel","amount":100,"currency":"INR","sourceId":"%s","categoryId":"%s"%s}
                """;
        String source = createSource(token);
        String category = createCategory(token);
        String dated = payload.formatted(source,category, """
                ,"createdAt":"2024-03-31T18:29:00Z"
                """);
        String id = JsonPath.read(mockMvc.perform(post("/transactions").header("Authorization",auth)
                .contentType(APPLICATION_JSON).content(dated)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.createdAt").value("2024-03-31T18:29:00Z"))
                .andReturn().getResponse().getContentAsString(),"$.id");
        var url = "/transactions/"+id;
        mockMvc.perform(put(url).header("Authorization",auth).contentType(APPLICATION_JSON)
                .content(dated.replace("18:29","18:30"))).andExpect(status().isOk());
        mockMvc.perform(put(url).header("Authorization",auth).contentType(APPLICATION_JSON)
                .content(payload.formatted(source,category,"").replace("Travel","Train")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.createdAt").value("2024-03-31T18:30:00Z"));
        mockMvc.perform(get("/transactions/statement?to=2024-03-31T18:29:59Z").header("Authorization",auth))
                .andExpect(jsonPath("$.rows").isEmpty());
        mockMvc.perform(get("/transactions?timeZone=Asia/Kolkata").header("Authorization",auth))
                .andExpect(jsonPath("$.dailyTotals.2024-04-01.expense").value(100));
        mockMvc.perform(post("/transactions").header("Authorization",auth).contentType(APPLICATION_JSON)
                .content(dated.replace("2024","9999"))).andExpect(status().isBadRequest());
        assertSourceBalance(token,900);
    }

    @Test
    void activeScheduleProtectsItsSettingsUntilStopped() throws Exception {
        String token = registerAndLogin(uniqueName());
        String auth = "Bearer " + token;
        String source = createSource(token);
        String payment = createPayment(token);
        String category = createCategory(token);
        String scheduleId = JsonPath.read(schedule(token, source, """
                "action":"EXPENSE","amount":25,"frequency":"ONCE","categoryId":"%s","paymentId":"%s"
                """.formatted(category, payment)), "$.id");
        var paths = java.util.List.of("/sources/"+source, "/payments/"+payment, "/categories/"+category);
        for (String path : paths) {
            mockMvc.perform(delete(path).header("Authorization", auth)).andExpect(status().isConflict());
        }
        mockMvc.perform(put("/categories/"+category).header("Authorization",auth).contentType(APPLICATION_JSON)
                .content("""
                        {"name":"Salary","type":"INCOME"}
                        """)).andExpect(status().isConflict());
        mockMvc.perform(delete("/schedules/"+scheduleId).header("Authorization",auth)).andExpect(status().isOk());
        for (String path : paths) {
            mockMvc.perform(delete(path).header("Authorization", auth)).andExpect(status().is2xxSuccessful());
        }
    }

    @Test
    void sourceAmountsMustFitDatabasePrecision() throws Exception {
        String auth = "Bearer " + registerAndLogin(uniqueName());
        for (String amount : java.util.List.of("12.345","100000000000000000")) {
            mockMvc.perform(post("/sources").header("Authorization",auth).contentType(APPLICATION_JSON)
                    .content("""
                            {"type":"cash","name":"Cash","balance":%s}
                            """.formatted(amount))).andExpect(status().isBadRequest());
        }
    }

    @Test
    void budgetUsesLatestPriorLimitAndRespectsStopAndRestart() throws Exception {
        String auth = "Bearer " + registerAndLogin(uniqueName());
        for (String item : java.util.List.of("2025-01:50","2025-04:80","2025-07:120","2025-09:0","2025-11:200")) {
            String[] parts = item.split(":");
            mockMvc.perform(put("/budgets").header("Authorization", auth).contentType(APPLICATION_JSON)
                    .content("""
                            {"month":"%s","amount":%s,"rollover":true}
                            """.formatted(parts[0],parts[1]))).andExpect(status().isOk());
        }
        mockMvc.perform(get("/budgets?month=2025-07").header("Authorization",auth))
                .andExpect(jsonPath("$[0].amount").value(120)).andExpect(jsonPath("$[0].carried").value(80));
        mockMvc.perform(get("/budgets?month=2025-08").header("Authorization",auth))
                .andExpect(jsonPath("$[0].carried").value(120));
        mockMvc.perform(get("/budgets?month=2025-10").header("Authorization",auth)).andExpect(jsonPath("$").isEmpty());
        mockMvc.perform(get("/budgets?month=2025-11").header("Authorization",auth))
                .andExpect(jsonPath("$[0].carried").value(0));
    }

    @Test
    void dashboardComparesPriorPeriodAndSubtractsCardDebtWithoutCountingTransfers() throws Exception {
        var token = registerAndLogin(uniqueName());
        var auth = "Bearer "+token;
        var source = createSource(token);
        var today = java.time.LocalDate.now(java.time.ZoneOffset.UTC);
        var previous = today.minusMonths(1);
        var category = createCategory(token);
        mockMvc.perform(post("/transactions").header("Authorization",auth).contentType(APPLICATION_JSON)
                .content("""
                        {"description":"Train","currency":"INR","sourceId":"%s","categoryId":"%s",
                         "createdAt":"%sT12:00:00Z","amount":100}
                        """.formatted(source,category,previous))).andExpect(status().isCreated());
        String card = JsonPath.read(mockMvc.perform(post("/sources").header("Authorization",auth)
                .contentType(APPLICATION_JSON).content("""
                        {"name":"Visa","type":"card","lastFour":"1234","balance":125,"creditLimit":5000}
                        """)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(),"$.id");
        mockMvc.perform(post("/transfers").header("Authorization",auth).contentType(APPLICATION_JSON)
                .content("""
                        {"originId":"%s","destinationId":"%s","requestId":"%s","amount":25}
                        """.formatted(source,card,UUID.randomUUID()))).andExpect(status().isOk());
        mockMvc.perform(get("/dashboard").header("Authorization",auth))
                .andExpect(jsonPath("$.accounts.length()").value(2))
                .andExpect(jsonPath("$.accounts[1].lastFour").value("1234"))
                .andExpect(jsonPath("$.accounts[1].balance").value(100))
                .andExpect(jsonPath("$.accounts[1].creditLimit").doesNotExist())
                .andExpect(jsonPath("$.financeRevision").isString())
                .andExpect(jsonPath("$.summary.previousExpense").value(100))
                .andExpect(jsonPath("$.summary.previousThrough").value(previous.toString()))
                .andExpect(jsonPath("$.summary.expense").value(0))
                .andExpect(jsonPath("$.summary.income").value(0));
        int days = today.lengthOfMonth()-today.getDayOfMonth()+1;
        mockMvc.perform(get("/availability").header("Authorization",auth))
                .andExpect(jsonPath("$.netWorth.total").value(775))
                .andExpect(jsonPath("$.netWorth.cards").value(100))
                .andExpect(jsonPath("$.daysLeft").value(days))
                .andExpect(jsonPath("$.dailyLimit").value((87500/days)/100.0));
        var other = "Bearer "+registerAndLogin(uniqueName());
        mockMvc.perform(get("/availability").header("Authorization",other))
                .andExpect(jsonPath("$.netWorth.total").value(0)).andExpect(jsonPath("$.forecast.upcoming").isEmpty());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"RD", "CHIT", "FD"})
    void importSkipsOpeningExpenseAndContinuesPayments(String kind) throws Exception {
        String token = registerAndLogin(uniqueName());
        String auth = "Bearer " + token;
        String source = createSource(token);
        String method = createPayment(token);
        var today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"));
        boolean fd = kind.equals("FD");
        var start = today.minusDays(1);
        String body = """
                {"direction":"DEBIT","kind":"%s","name":"Savings","provider":"Test","principal":100,
                 "frequency":"DAILY","contributionCount":3,"importedContributions":%d,"maturityDate":"%s",
                 "movement":%s}
                """.formatted(kind, fd ? 1 : 2, today.plusMonths(3), fd
                ? "{\"date\":\"" + start + "\",\"timeZone\":\"Asia/Kolkata\",\"requestId\":\"" + java.util.UUID.randomUUID() + "\"}"
                : movement(source, method).replace("2025-01-01", start.toString()));
        var result = mockMvc.perform(post("/investments").header("Authorization", auth).contentType(APPLICATION_JSON)
                .content(body)).andExpect(status().isOk()).andExpect(jsonPath("$.principal").value(kind.equals("RD") ? 200 : 100))
                .andExpect(jsonPath("$.openingTransactionId").doesNotExist()).andReturn().getResponse().getContentAsString();
        assertSourceBalance(token, 1000);
        mockMvc.perform(get("/schedules").header("Authorization", auth))
                .andExpect(jsonPath("$.active.length()").value(fd ? 0 : 1));
        if (fd) return;
        String id = JsonPath.read(result, "$.id");
        mockMvc.perform(post("/investments/" + id + "/payments").header("Authorization", auth).contentType(APPLICATION_JSON)
                .content("""
                        {"contributionNumber":3,"principal":75,"movement":%s}
                        """.formatted(movement(source, method).replace("2025-01-01", today.toString()))))
                .andExpect(status().isOk());
        assertSourceBalance(token, kind.equals("RD") ? 900 : 925);
    }

    @Test
    void importedSchemePreservesIndividualAmountsWithoutPosting() throws Exception {
        String token = registerAndLogin(uniqueName());
        String auth = "Bearer " + token;
        String source = createSource(token);
        String body = """
                {"direction":"DEBIT","kind":"CHIT","name":"Savings","provider":"Test","principal":100,
                 "contributionCount":3,"importedContributions":2,"importedAmounts":%s,"movement":%s}
                """;
        String movement = movement(source, createPayment(token));
        for (String invalid : java.util.List.of("[100]", "[30,60]", "[0,100]", "[25.555,74.445]")) {
            mockMvc.perform(post("/investments").header("Authorization", auth).contentType(APPLICATION_JSON)
                    .content(body.formatted(invalid, movement))).andExpect(status().isBadRequest());
        }
        mockMvc.perform(post("/investments").header("Authorization", auth).contentType(APPLICATION_JSON)
                .content(body.formatted("[30.25,69.75]", movement))).andExpect(status().isOk());
        mockMvc.perform(get("/investments").header("Authorization", auth))
                .andExpect(jsonPath("$[0].importedAmounts[0]").value(30.25))
                .andExpect(jsonPath("$[0].importedAmounts[1]").value(69.75))
                .andExpect(jsonPath("$[0].principal").value(100))
                .andExpect(jsonPath("$[0].payments").isEmpty());
        assertSourceBalance(token, 1000);
    }

    @Test
    void dashboardNumbersDailyDepositsAfterImportedPayments() throws Exception {
        String token = registerAndLogin(uniqueName());
        String auth = "Bearer " + token;
        var today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"));
        String movement = movement(createSource(token), createPayment(token))
                .replace("2025-01-01", today.minusDays(10).toString());
        mockMvc.perform(post("/investments").header("Authorization", auth).contentType(APPLICATION_JSON)
                .content("""
                        {"direction":"DEBIT","kind":"RD","name":"Savings","provider":"Bank","principal":100,
                         "frequency":"DAILY","contributionCount":24,"importedContributions":11,"movement":%s}
                        """.formatted(movement))).andExpect(status().isOk());
        mockMvc.perform(get("/availability").param("timeZone", "Asia/Kolkata").header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.forecast.upcoming.length()").value(6))
                .andExpect(jsonPath("$.forecast.upcoming[0].name").value("Savings · Contribution 12"))
                .andExpect(jsonPath("$.forecast.upcoming[5].name").value("Savings · Contribution 17"));
    }

    @Test
    void editImportedInvestmentReschedulesWithoutPosting() throws Exception {
        String token = registerAndLogin(uniqueName());
        String auth = "Bearer " + token;
        String source = createSource(token);
        var today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"));
        String movement = movement(source, createPayment(token)).replace("2025-01-01", today.minusDays(1).toString());
        String body = """
                {"direction":"DEBIT","kind":"RD","name":"Savings","provider":"Bank","principal":100,
                 "frequency":"DAILY","contributionCount":24,"importedContributions":2,"movement":%s}
                """.formatted(movement);
        String id = JsonPath.read(mockMvc.perform(post("/investments").header("Authorization", auth)
                .contentType(APPLICATION_JSON).content(body)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.id");
        String edit = body.replace("Savings", "Updated").replace("DAILY", "MONTHLY").replace(":100", ":150");
        String url = "/investments/" + id + "?expectedPayments=0";
        mockMvc.perform(put(url).header("Authorization", "Bearer " + registerAndLogin(uniqueName()))
                .contentType(APPLICATION_JSON).content(edit)).andExpect(status().isNotFound());
        mockMvc.perform(put(url).header("Authorization", auth).contentType(APPLICATION_JSON).content(edit))
                .andExpect(status().isOk()).andExpect(jsonPath("$.principal").value(300))
                .andExpect(jsonPath("$.maturityDate").value(today.minusDays(1).plusMonths(24).toString()));
        mockMvc.perform(get("/schedules").header("Authorization", auth))
                .andExpect(jsonPath("$.active.length()").value(1))
                .andExpect(jsonPath("$.active[0].plan.name").value("Updated · Contribution 3"))
                .andExpect(jsonPath("$.active[0].plan.amount").value(150))
                .andExpect(jsonPath("$.active[0].dueDate").value(today.minusDays(1).plusMonths(2).toString()));
        assertSourceBalance(token, 1000);
    }

    @Test
    void correctingImportedAmountsPreservesSubsequentPostedContributions() throws Exception {
        String token = registerAndLogin(uniqueName());
        String auth = "Bearer " + token;
        String source = createSource(token);
        String method = createPayment(token);
        String body = """
                {"direction":"DEBIT","kind":"CHIT","name":"Savings","provider":"Test","principal":100,
                 "contributionCount":4,"importedContributions":2,"importedAmounts":[30,70],"movement":%s}
                """.formatted(movement(source, method));
        String id = JsonPath.read(mockMvc.perform(post("/investments").header("Authorization", auth)
                .contentType(APPLICATION_JSON).content(body)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.id");
        String url = "/investments/" + id;
        mockMvc.perform(post(url + "/payments").header("Authorization", auth).contentType(APPLICATION_JSON)
                .content("""
                        {"contributionNumber":3,"principal":75,"movement":%s}
                        """.formatted(movement(source, method)))).andExpect(status().isOk());
        String edit = body.replace("[30,70]", "[30,90]").replace("principal\":100", "principal\":120");
        mockMvc.perform(put(url).param("expectedPayments","0").header("Authorization",auth)
                .contentType(APPLICATION_JSON).content(edit)).andExpect(status().isConflict());
        mockMvc.perform(put(url).param("expectedPayments","1").header("Authorization",auth)
                .contentType(APPLICATION_JSON).content(edit)).andExpect(status().isOk());
        mockMvc.perform(get("/investments").header("Authorization",auth))
                .andExpect(jsonPath("$[0].principal").value(195))
                .andExpect(jsonPath("$[0].outstanding").value(195))
                .andExpect(jsonPath("$[0].importedAmounts[1]").value(90))
                .andExpect(jsonPath("$[0].payments[0].contributionNumber").value(3));
        assertSourceBalance(token, 925);
    }

    @Test
    void netWorthDetailsMatchDashboardAndAreOwnerScoped() throws Exception {
        String token = registerAndLogin(uniqueName());
        String auth = "Bearer " + token;
        var source = createSource(token);
        mockMvc.perform(post("/investments").header("Authorization",auth).contentType(APPLICATION_JSON)
                .content("""
                    {"direction":"DEBIT","kind":"FD","name":"Reserve","provider":"Bank","principal":250,
                     "maturityDate":"2031-05-01","movement":%s}
                    """.formatted(movement(source, createPayment(token))))).andExpect(status().isOk());
        mockMvc.perform(get("/net-worth").header("Authorization",auth)).andExpect(status().isOk())
                .andExpect(jsonPath("$.netWorth.total").value(1000))
                .andExpect(jsonPath("$.liquid").value(750))
                .andExpect(jsonPath("$.investments[0].principal").value(250))
                .andExpect(jsonPath("$.investments[0].maturityDate").value("2031-05-01"))
                .andExpect(jsonPath("$.investments[0].provider").doesNotExist());
        mockMvc.perform(get("/availability").header("Authorization",auth))
                .andExpect(jsonPath("$.netWorth.total").value(1000))
                .andExpect(jsonPath("$.financeRevision").isString());
        mockMvc.perform(get("/net-worth").header("Authorization","Bearer " + registerAndLogin(uniqueName())))
                .andExpect(jsonPath("$.netWorth.total").value(0))
                .andExpect(jsonPath("$.investments").isEmpty());
    }
}
