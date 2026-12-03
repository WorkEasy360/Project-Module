package com.projectmodule.security.oidc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.SignedJWT;
import com.projectmodule.security.Workeasy360Properties;
import com.projectmodule.security.support.TestClientKeys;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("The WorkEasy360 sign-in compatibility document (workeasy360-sso/1)")
class CompatibilityDocumentTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-30T10:00:00Z"), ZoneOffset.UTC);

    private static Workeasy360Properties properties(boolean ec) {
        return new Workeasy360Properties("https://auth.workeasy360.test", "client-123",
                "https://ops.example.test/api/auth/callback/workeasy360",
                ec ? TestClientKeys.EC_KEY_ID : TestClientKeys.RSA_KEY_ID,
                (ec ? TestClientKeys.EC_FILE : TestClientKeys.RSA_FILE).toString(), null,
                "easy_project", "https://ops.example.test/", Duration.ofHours(1), Duration.ofSeconds(10), "member", null);
    }

    @Test
    @DisplayName("names the product, its client, issuer and addresses on the redirect URI's origin")
    void facts() {
        Map<String, Object> doc = CompatibilityDocument.build(properties(false), null, CLOCK);
        assertThat(doc).containsEntry("schema", "workeasy360-sso/1")
                .containsEntry("product_code", "easy_project")
                .containsEntry("client_id", "client-123")
                .containsEntry("issuer", "https://auth.workeasy360.test")
                .containsEntry("token_endpoint_auth_method", "private_key_jwt")
                .containsEntry("launch_url", "https://ops.example.test/")
                .containsEntry("redirect_uris", List.of("https://ops.example.test/api/auth/callback/workeasy360"))
                .containsEntry("post_logout_redirect_uris", List.of("https://ops.example.test/"))
                .containsEntry("backchannel_logout_uri",
                        "https://ops.example.test/api/auth/workeasy360/backchannel-logout")
                .doesNotContainKey("proof");
    }

    @ParameterizedTest(name = "EC key: {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("publishes only the public key, and a challenge gets a proof that verifies with it")
    @SuppressWarnings("unchecked")
    void publicKeyAndProof(boolean ec) throws Exception {
        String challenge = "c".repeat(43);
        Map<String, Object> doc = CompatibilityDocument.build(properties(ec), challenge, CLOCK);
        List<Map<String, Object>> keys = (List<Map<String, Object>>) ((Map<String, Object>) doc.get("jwks")).get("keys");
        assertThat(keys).hasSize(1);
        Map<String, Object> published = keys.get(0);
        assertThat(published).containsEntry("kid", ec ? TestClientKeys.EC_KEY_ID : TestClientKeys.RSA_KEY_ID)
                .containsEntry("use", "sig")
                .containsEntry("alg", ec ? "ES256" : "RS256")
                .doesNotContainKeys("d", "p", "q", "dp", "dq", "qi");

        SignedJWT proof = SignedJWT.parse((String) doc.get("proof"));
        assertThat(proof.getHeader().getType().getType()).isEqualTo("w360-sso-setup+jwt");
        assertThat(proof.getHeader().getKeyID()).isEqualTo(published.get("kid"));
        JWK key = JWK.parse(published);
        JWSVerifier verifier = ec ? new ECDSAVerifier((ECKey) key) : new RSASSAVerifier((RSAKey) key);
        assertThat(proof.verify(verifier)).isTrue();
        var claims = proof.getJWTClaimsSet();
        assertThat(claims.getIssuer()).isEqualTo("client-123");
        assertThat(claims.getSubject()).isEqualTo("client-123");
        assertThat(claims.getAudience()).containsExactly("https://auth.workeasy360.test/sso-setup");
        assertThat(claims.getStringClaim("nonce")).isEqualTo(challenge);
        assertThat(claims.getStringClaim("product_code")).isEqualTo("easy_project");
        assertThat(claims.getJWTID()).isNotBlank();
        assertThat(Duration.between(claims.getIssueTime().toInstant(), claims.getExpirationTime().toInstant()))
                .isLessThanOrEqualTo(Duration.ofSeconds(300));
    }

    @Test
    @DisplayName("never signs anything but a challenge of the contract shape")
    void challengeShape() {
        for (String bad : new String[] {"short", "x".repeat(129), "a".repeat(40) + "!", "../".repeat(20)}) {
            assertThat(CompatibilityDocument.CHALLENGE.matcher(bad).matches()).isFalse();
            assertThatThrownBy(() -> CompatibilityDocument.build(properties(false), bad, CLOCK))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
