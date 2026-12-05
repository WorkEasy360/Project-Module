package com.projectmodule.security.oidc;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.projectmodule.security.Workeasy360Properties;
import com.projectmodule.security.backchannel.BackchannelLogoutController;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The WorkEasy360 sign-in compatibility document ({@code workeasy360-sso/1}, platform ADR-074): the public facts
 * WorkEasy360's Super Admin reads from {@code https://<product host>/.well-known/workeasy360-sso} to register and
 * activate Easy Project's sign-in automatically. The contract is the connector's {@code docs/compatibility.md};
 * Easy Project serves the same document from its own Spring client.
 *
 * <p>Nothing in it is secret: the product code, client id, issuer, addresses and the PUBLIC half of the
 * {@code private_key_jwt} key. A challenge adds a proof: a short JWS signed with the private key, typed
 * {@code w360-sso-setup+jwt}, audience {@code <issuer>/sso-setup} (never the token endpoint, so it can never serve
 * as a client assertion), valid 120 seconds.
 */
public final class CompatibilityDocument {

    public static final String SCHEMA = "workeasy360-sso/1";
    public static final String PROOF_TYPE = "w360-sso-setup+jwt";
    public static final Pattern CHALLENGE = Pattern.compile("^[A-Za-z0-9_-]{32,128}$");
    static final long PROOF_LIFETIME_SECONDS = 120;
    static final Map<String, String> CONNECTOR =
            Map.of("name", "easy-project-workeasy360", "version", "1.0.0", "framework", "spring-security");

    private CompatibilityDocument() {
    }

    /** The redirect URI's origin: every published address lives there. Empty when it is not a URL. */
    static String origin(String redirectUri) {
        try {
            URI uri = URI.create(redirectUri == null ? "" : redirectUri);
            if (uri.getScheme() == null || uri.getHost() == null) {
                return "";
            }
            return uri.getScheme() + "://" + uri.getRawAuthority();
        } catch (IllegalArgumentException exception) {
            return "";
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    /**
     * The document; a non-null challenge (validated with {@link #CHALLENGE}) adds the proof.
     *
     * @throws IllegalArgumentException when the key cannot be read (its message never holds key material)
     */
    public static Map<String, Object> build(Workeasy360Properties properties, String challenge, Clock clock) {
        JWK key = ClientKey.parse(
                ClientKey.readPem(properties.privateKeyFile(), properties.privateKey()), properties.keyId());
        String origin = origin(properties.redirectUri());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("schema", SCHEMA);
        body.put("product_code", properties.productCode());
        body.put("client_id", properties.clientId());
        body.put("issuer", properties.issuer());
        body.put("connector", CONNECTOR);
        body.put("token_endpoint_auth_method", "private_key_jwt");
        body.put("launch_url", origin.isEmpty() ? "" : origin + "/");
        body.put("redirect_uris", List.of(properties.redirectUri()));
        body.put("post_logout_redirect_uris", hasText(properties.postLogoutRedirectUri())
                ? List.of(properties.postLogoutRedirectUri()) : List.of());
        body.put("backchannel_logout_uri", origin.isEmpty() ? "" : origin + BackchannelLogoutController.PATH);
        body.put("jwks", Map.of("keys", List.of(key.toPublicJWK().toJSONObject())));
        if (challenge != null) {
            body.put("proof", proof(properties, key, challenge, clock));
        }
        return body;
    }

    static String proof(Workeasy360Properties properties, JWK key, String challenge, Clock clock) {
        if (challenge == null || !CHALLENGE.matcher(challenge).matches()) {
            throw new IllegalArgumentException("invalid challenge");
        }
        Instant now = clock.instant();
        String issuer = properties.issuer().replaceAll("/+$", "");
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(properties.clientId())
                .subject(properties.clientId())
                .audience(issuer + "/sso-setup")
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(PROOF_LIFETIME_SECONDS)))
                .jwtID(UUID.randomUUID().toString())
                .claim("nonce", challenge)
                .claim("product_code", properties.productCode())
                .build();
        JWSAlgorithm algorithm = key instanceof ECKey ? JWSAlgorithm.ES256 : JWSAlgorithm.RS256;
        JWSHeader header = new JWSHeader.Builder(algorithm)
                .keyID(key.getKeyID())
                .type(new JOSEObjectType(PROOF_TYPE))
                .build();
        try {
            JWSSigner signer = key instanceof ECKey ec ? new ECDSASigner(ec) : new RSASSASigner((RSAKey) key);
            SignedJWT jwt = new SignedJWT(header, claims);
            jwt.sign(signer);
            return jwt.serialize();
        } catch (JOSEException exception) {
            throw new IllegalArgumentException("The proof could not be signed.");
        }
    }
}
