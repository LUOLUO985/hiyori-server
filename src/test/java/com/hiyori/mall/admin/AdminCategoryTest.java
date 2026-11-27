package com.hiyori.mall.admin;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** 分类管理：用网页管理密码（测试密码 4321）登录后增删改排；用单独的内存库，不影响其他测试 */
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = {
        "app.upload.dir=${java.io.tmpdir}/hiyori-test-uploads",
        "spring.datasource.url=jdbc:h2:mem:hiyori-cat;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "app.owner.pin-hash=pbkdf2_sha256:1000:PExnTbdta+gRdmW0Bwx0Vg==:Q5WXERjDUO3AFGAHHnJ+qurjJ3anr5zHoah/iFpAxbo=",
})
class AdminCategoryTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper om;
    String auth;

    @BeforeEach
    void login() throws Exception {
        String res = mvc.perform(post("/api/auth/owner-pin").contentType(MediaType.APPLICATION_JSON).content("{\"pin\":\"4321\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        auth = "Bearer " + om.readTree(res).at("/data/token").asText();
    }

    @Test
    void newCategoriesFromMigrationHoldTheirProducts() throws Exception {
        mvc.perform(get("/api/products").param("cat", "produce").param("size", "50"))
                .andExpect(jsonPath("$.data.list[*].name", hasItem(containsString("苦瓜"))));
        mvc.perform(get("/api/products").param("cat", "canned").param("size", "50"))
                .andExpect(jsonPath("$.data.list[*].name", hasItem(containsString("午餐肉"))));
        mvc.perform(get("/api/categories"))
                .andExpect(jsonPath("$.data[0].id", is("deals")))
                .andExpect(jsonPath("$.data[1].id", is("produce")));
    }

    @Test
    void createRenameReorderAndDelete() throws Exception {
        // 新建：编码由英文名生成；没有商品时公开接口看不到，后台能看到
        mvc.perform(post("/api/admin/categories").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"韩国食品\",\"nameEn\":\"Korean Food\",\"emoji\":\"🇰🇷\",\"desc\":\"拉面辣酱\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id", is("koreanfood")))
                .andExpect(jsonPath("$.data.total", is(0)));
        mvc.perform(get("/api/categories")).andExpect(jsonPath("$.data[*].id", not(hasItem("koreanfood"))));
        mvc.perform(get("/api/admin/categories").header("Authorization", auth))
                .andExpect(jsonPath("$.data[*].id", hasItem("koreanfood")));

        // 改名
        mvc.perform(put("/api/admin/categories/koreanfood").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"韩式美食\",\"emoji\":\"🍜\"}"))
                .andExpect(jsonPath("$.data.name", is("韩式美食")));

        // 排序：把它挪到最前面（特价不管传在哪都固定第一）
        JsonNode list = body(mvc.perform(get("/api/admin/categories").header("Authorization", auth)));
        List<String> ids = new ArrayList<>();
        list.forEach(c -> ids.add(c.get("id").asText()));
        ids.remove("koreanfood");
        ids.remove("deals");
        ids.add(0, "koreanfood");
        ids.add("deals");
        mvc.perform(put("/api/admin/categories/order").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsString(Map.of("ids", ids))))
                .andExpect(jsonPath("$.data[0].id", is("deals")))
                .andExpect(jsonPath("$.data[1].id", is("koreanfood")));

        // 有商品的分类不能删；特价不能删；空的能删
        mvc.perform(delete("/api/admin/categories/sauce").header("Authorization", auth))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.msg", containsString("还有")));
        mvc.perform(delete("/api/admin/categories/deals").header("Authorization", auth))
                .andExpect(status().isBadRequest());
        mvc.perform(delete("/api/admin/categories/koreanfood").header("Authorization", auth))
                .andExpect(status().isOk());
        mvc.perform(get("/api/admin/categories/koreanfood").header("Authorization", auth))
                .andExpect(status().isNotFound());
    }

    @Test
    void customersCannotManageCategories() throws Exception {
        mvc.perform(get("/api/admin/categories")).andExpect(status().isUnauthorized());
    }

    private JsonNode body(ResultActions r) throws Exception {
        return om.readTree(r.andReturn().getResponse().getContentAsString()).get("data");
    }
}
