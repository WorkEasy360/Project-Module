package com.projectmodule.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.projectmodule.security.support.FakeWorkeasy360;
import com.projectmodule.security.support.SsoFlowTestBase;
import com.projectmodule.security.support.TestClientKeys;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("GET /.well-known/workeasy360-sso, through the real security filter chains")
class CompatibilityDocumentEndpointTest extends SsoFlowTestBase {

    private static final String PATH = "/.well-known/workeasy360-sso";

    @Test
    @DisplayName("is public, never cached and opens no session")
    void publicDocument() throws Exception {
        mvc.perform(get(PATH))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", Matchers.containsString("no-store")))
                .andExpect(cookie().doesNotExist("SESSION"))
                .andExpect(cookie().doesNotExist("JSESSIONID"))
                .andExpect(jsonPath("$.schema").value("workeasy360-sso/1"))
                .andExpect(jsonPath("$.product_code").value("easy_project"))
                .andExpect(jsonPath("$.client_id").value(FakeWorkeasy360.CLIENT_ID))
                .andExpect(jsonPath("$.redirect_uris[0]").value(FakeWorkeasy360.REDIRECT_URI))
                .andExpect(jsonPath("$.jwks.keys[0].kid").value(TestClientKeys.RSA_KEY_ID))
                .andExpect(jsonPath("$.jwks.keys[0].d").doesNotExist())
                .andExpect(jsonPath("$.proof").doesNotExist());
    }

    @Test
    @DisplayName("answers a well-formed challenge with a proof and refuses anything else")
    void challenge() throws Exception {
        mvc.perform(get(PATH).param("challenge", "c".repeat(43)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.proof").isString());
        mvc.perform(get(PATH).param("challenge", "short"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_challenge"));
    }
}
