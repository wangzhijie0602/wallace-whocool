package com.wallace.whocool.common;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

class ApiExceptionHandlerTest {
    private static final String PATH = "/api/echo";

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new EchoController())
            .setControllerAdvice(new ApiExceptionHandler())
            .build();

    @Test
    void preservesMethodNotAllowedStatusAndAllowHeader() throws Exception {
        mvc.perform(get(PATH))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string(HttpHeaders.ALLOW, "POST"))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void preservesUnsupportedMediaTypeStatusAndSupportedTypeHeader() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.TEXT_PLAIN).content("示例内容"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(header().string(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void malformedJsonReturnsThePublicValidationError() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"secret\""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.message").value("请求格式或字段不符合要求"));
    }

    @RestController
    static class EchoController {
        @PostMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
        Map<String, String> echo(@RequestBody Map<String, String> request) {
            return request;
        }
    }
}
