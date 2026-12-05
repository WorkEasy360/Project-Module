package com.projectmodule.security.web;

import com.projectmodule.security.Workeasy360Properties;
import com.projectmodule.security.oidc.CompatibilityDocument;
import java.time.Clock;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /.well-known/workeasy360-sso}: the sign-in compatibility document the WorkEasy360 automatic setup
 * reads (platform ADR-074; {@link CompatibilityDocument}). Public by definition, since WorkEasy360 reads it before
 * any sign-in can exist, and nothing in it is secret. It has its own stateless security filter chain
 * ({@code SecurityConfiguration}). Never cached; 400 for a malformed challenge; 404 while this deployment does not
 * sign in with WorkEasy360; 503 when the key cannot be read (nothing about the key is ever said).
 */
@RestController
public class CompatibilityDocumentController {

    public static final String PATH = "/.well-known/workeasy360-sso";
    private static final Logger log = LoggerFactory.getLogger(CompatibilityDocumentController.class);

    private final Workeasy360Properties properties;
    private final Clock clock;

    @Autowired
    public CompatibilityDocumentController(Workeasy360Properties properties) {
        this(properties, Clock.systemUTC());
    }

    CompatibilityDocumentController(Workeasy360Properties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    @GetMapping(path = PATH, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> document(
            @RequestParam(name = "challenge", required = false) String challenge) {
        if (!properties.isConfigured()) {
            return answer(HttpStatus.NOT_FOUND, Map.of("error", "not_found"));
        }
        if (challenge != null && !CompatibilityDocument.CHALLENGE.matcher(challenge).matches()) {
            return answer(HttpStatus.BAD_REQUEST, Map.of("error", "invalid_challenge"));
        }
        try {
            return answer(HttpStatus.OK, CompatibilityDocument.build(properties, challenge, clock));
        } catch (IllegalArgumentException exception) {
            log.warn("workeasy360.compatibility.unavailable");
            return answer(HttpStatus.SERVICE_UNAVAILABLE, Map.of("error", "not_configured"));
        }
    }

    private static ResponseEntity<Map<String, Object>> answer(HttpStatus status, Map<String, Object> body) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
    }
}
