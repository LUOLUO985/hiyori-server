package com.hiyori.mall.auth;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hiyori.mall.config.AppProperties;
import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** 店主密码：测试专用密码 4321（真实密码只以摘要形式存在服务器 .env 里） */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "app.upload.dir=${java.io.tmpdir}/hiyori-test-uploads",
        "app.owner.pin-hash=" + OwnerPinTest.HASH_4321,
})
class OwnerPinTest {

    static final String HASH_4321 = "pbkdf2_sha256:1000:PExnTbdta+gRdmW0Bwx0Vg==:Q5WXERjDUO3AFGAHHnJ+qurjJ3anr5zHoah/iFpAxbo=";
    static final String HASH_9999 = "pbkdf2_sha256$1000$32JJ+KW6b6gXyposHHY9sQ==$kcNB0szm0i7LpOhSZhmxoGJ4KAKCEdTJJtO9ZJz8hMk=";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;
    @Autowired OwnerPinService pins;
    @Autowired JwtService jwt;

    @AfterEach
    void reset() {
        pins.resetForTests();
        pins.setClockForTests(Clock.systemUTC());
    }

    @Test
    void wrongPinIsRejectedAndUserStaysCustomer() throws Exception {
        String alice = "Bearer " + login("alice");
        pin(alice, "0000")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.msg", containsString("还可以再试 4 次")));
        mvc.perform(get("/api/admin/products").header("Authorization", alice)).andExpect(status().isForbidden());
    }

    @Test
    void rightPinGivesTemporaryOwnerToken() throws Exception {
        String carol = "Bearer " + login("carol");
        String res = pin(carol, "4321")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.user.role", is("ADMIN")))
                .andExpect(jsonPath("$.data.user.adminUntil", notNullValue()))
                .andExpect(jsonPath("$.data.expiresIn", is(12 * 3600)))
                .andReturn().getResponse().getContentAsString();
        String owner = "Bearer " + om.readTree(res).at("/data/token").asText();

        mvc.perform(get("/api/admin/products").header("Authorization", owner)).andExpect(status().isOk());
        mvc.perform(get("/api/me").header("Authorization", owner))
                .andExpect(jsonPath("$.data.role", is("ADMIN")))
                .andExpect(jsonPath("$.data.adminUntil", notNullValue()));
        // 原来的普通 token 仍然只是顾客
        mvc.perform(get("/api/admin/products").header("Authorization", carol)).andExpect(status().isForbidden());
        mvc.perform(get("/api/me").header("Authorization", carol))
                .andExpect(jsonPath("$.data.role", is("USER")))
                .andExpect(jsonPath("$.data.adminUntil", nullValue()));
    }

    @Test
    void needsWechatLoginFirst() throws Exception {
        mvc.perform(post("/api/me/owner-pin").contentType(MediaType.APPLICATION_JSON).content("{\"pin\":\"4321\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void fiveWrongTriesLockThatUserEvenForTheRightPin() throws Exception {
        String bob = "Bearer " + login("bob");
        for (int i = 0; i < 4; i++) pin(bob, "1111").andExpect(status().isBadRequest());
        pin(bob, "1111").andExpect(status().isTooManyRequests());
        pin(bob, "4321").andExpect(status().isTooManyRequests()); // 锁定中输对也不行

        // 15 分钟后解锁
        pins.setClockForTests(Clock.offset(Clock.systemUTC(), Duration.ofMinutes(16)));
        pin(bob, "4321").andExpect(status().isOk());
    }

    @Test
    void tenWrongTriesFromAnyoneLockEveryoneForAnHour() throws Exception {
        String[] users = {"u1", "u2", "u3"};
        int[] tries = {4, 4, 2};
        for (int k = 0; k < users.length; k++) {
            String t = "Bearer " + login(users[k]);
            for (int i = 0; i < tries[k]; i++) pin(t, "2222").andExpect(status().isBadRequest());
        }
        String dave = "Bearer " + login("dave");
        pin(dave, "4321")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.msg", containsString("暂时锁定")));

        pins.setClockForTests(Clock.offset(Clock.systemUTC(), Duration.ofMinutes(61)));
        pin(dave, "4321").andExpect(status().isOk());
    }

    @Test
    void changingThePinRevokesOldOwnerTokens() {
        JwtService.TokenInfo fromOld = jwt.parse(jwt.issueOwner(1, Duration.ofHours(12), pins.version()));
        assertTrue(pins.accepts(fromOld));

        OwnerPinService newPin = new OwnerPinService(props(HASH_9999));
        assertFalse(newPin.accepts(fromOld));
        OwnerPinService off = new OwnerPinService(props(""));
        assertFalse(off.accepts(fromOld));
        assertFalse(pins.accepts(jwt.parse(jwt.issue(1)))); // 普通 token 不是店主
    }

    @Test
    void expiredOwnerTokenIsRejected() throws Exception {
        String carol = "Bearer " + login("carol2");
        String expired = jwt.issueOwner(jwt.parseUserId(carol.substring(7)), Duration.ofSeconds(-1), pins.version());
        mvc.perform(get("/api/admin/products").header("Authorization", "Bearer " + expired))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void webPinLoginWorksWithoutWechat() throws Exception {
        webPin("0000")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.msg", containsString("还可以再试 4 次")));
        String res = webPin("4321")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.user.role", is("ADMIN")))
                .andExpect(jsonPath("$.data.user.nickname", is("网页管理")))
                .andReturn().getResponse().getContentAsString();
        String owner = "Bearer " + om.readTree(res).at("/data/token").asText();
        mvc.perform(get("/api/admin/products").header("Authorization", owner)).andExpect(status().isOk());
    }

    @Test
    void webPinLocksAfterFiveWrongTries() throws Exception {
        for (int i = 0; i < 4; i++) webPin("1111").andExpect(status().isBadRequest());
        webPin("1111").andExpect(jsonPath("$.msg", containsString("分钟后再试")));
        // 锁定期间输对也不放行
        webPin("4321").andExpect(jsonPath("$.msg", containsString("分钟后再试")));
    }

    private org.springframework.test.web.servlet.ResultActions webPin(String pin) throws Exception {
        return mvc.perform(post("/api/auth/owner-pin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"pin\":\"" + pin + "\"}"));
    }

    private static AppProperties props(String hash) {
        return new AppProperties(null, null, null, null, null, new AppProperties.Owner(hash, 12));
    }

    private org.springframework.test.web.servlet.ResultActions pin(String auth, String pin) throws Exception {
        return mvc.perform(post("/api/me/owner-pin")
                .header("Authorization", auth)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"pin\":\"" + pin + "\"}"));
    }

    private String login(String code) throws Exception {
        String res = mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return om.readTree(res).at("/data/token").asText();
    }
}
