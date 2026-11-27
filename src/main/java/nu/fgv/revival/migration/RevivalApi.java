package nu.fgv.revival.migration;

import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.Map;

/**
 * Nyuppsättning's GraphQL API, called as the service account {@code fgv-revival-migration}, which holds {@code USER}
 * and {@code SUPER_ADMIN} on {@code fgv-revival}.
 */
@Component
public class RevivalApi {

    private final MigrationProperties properties;
    private final JsonMapper jsonMapper;
    private final RestClient rest = RestClient.create();
    private String token;
    private Instant tokenExpires = Instant.EPOCH;

    public RevivalApi(final MigrationProperties properties, final JsonMapper jsonMapper) {
        this.properties = properties;
        this.jsonMapper = jsonMapper;
    }

    /** The answer's {@code data}; GraphQL errors throw. */
    public JsonNode graphql(final String query, final Map<String, Object> variables) {
        final JsonNode response = rest.post().uri(properties.graphqlUrl())
                .header("Authorization", "Bearer " + token())
                .header("Accept-Language", "en")
                .contentType(MediaType.APPLICATION_JSON)
                // As bytes, so the request has a Content-Length rather than a chunked body
                .body(jsonMapper.writeValueAsBytes(Map.of("query", query, "variables", variables)))
                .retrieve()
                .body(JsonNode.class);

        if (response == null || response.has("errors") && !response.path("errors").isEmpty()) {
            throw new IllegalStateException("Nyuppsättning answered with errors: " + (response == null ? "nothing" : response.path("errors")));
        }
        return response.path("data");
    }

    private synchronized String token() {
        if (token != null && Instant.now().isBefore(tokenExpires)) {
            return token;
        }
        if (properties.clientSecret() == null || properties.clientSecret().isBlank()) {
            throw new IllegalStateException("No secret for " + properties.clientId() + ": set KEYCLOAK_CLIENT_SECRET");
        }

        final MultiValueMap<String, String> form = new LinkedMultiValueMap<>();

        form.add("grant_type", "client_credentials");
        form.add("client_id", properties.clientId());
        form.add("client_secret", properties.clientSecret());

        final JsonNode response = rest.post().uri(properties.tokenUrl())
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(JsonNode.class);

        if (response == null || response.path("access_token").asString("").isEmpty()) {
            throw new IllegalStateException("Keycloak gave no token for " + properties.clientId());
        }
        token = response.path("access_token").asString();
        // A minute's margin, so a long apply never sends a token about to expire
        tokenExpires = Instant.now().plusSeconds(Math.max(30, response.path("expires_in").asInt(300) - 60));
        return token;
    }
}
