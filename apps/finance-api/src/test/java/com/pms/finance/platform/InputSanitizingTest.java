// Tests that control characters are stripped from JSON strings and query parameters while line breaks stay.
package com.pms.finance.platform;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(InputSanitizingTest.Echo.class)
class InputSanitizingTest {

    @Autowired
    MockMvc mvc;

    @RestController
    static class Echo {

        @PostMapping("/api/v1/sanitizing-test/body")
        String body(@RequestBody Map<String, String> in) {
            return in.get("text").replace("\n", "[LF]") + "|" + in.get("text").length();
        }

        @GetMapping("/api/v1/sanitizing-test/param")
        String param(@RequestParam String q) {
            return q.replace("\n", "[LF]") + "|" + q.length();
        }
    }

    @Test
    void jsonStringsArriveStrippedWithNewlinesKept() throws Exception {
        mvc.perform(post("/api/v1/sanitizing-test/body").with(jwt()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"a\\u0007b\\u0000c\\nd\\u007fe\"}"))
                .andExpect(status().isOk())
                .andExpect(content().string("abc[LF]de|6"));
    }

    @Test
    void queryParametersAreStripped() throws Exception {
        mvc.perform(get("/api/v1/sanitizing-test/param").with(jwt()).param("q", "x\u0007y\u0000z\nw"))
                .andExpect(status().isOk())
                .andExpect(content().string("xyz[LF]w|5"));
    }
}
