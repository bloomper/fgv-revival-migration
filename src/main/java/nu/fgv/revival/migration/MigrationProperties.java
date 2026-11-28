package nu.fgv.revival.migration;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;

/**
 * Settings, from {@code application.yml} and the environment.
 *
 * @param docx         the guide as a Word document
 * @param workRoot     the proposal ({@code guide.json}) and the server's answers ({@code results/})
 * @param tokenUrl     Keycloak's token endpoint
 * @param clientId     the service account's client, {@code fgv-revival-migration}
 * @param clientSecret its secret
 * @param graphqlUrl   Nyuppsättning's GraphQL endpoint
 */
@ConfigurationProperties("migration")
public record MigrationProperties(Path docx, Path workRoot, String tokenUrl, String clientId, String clientSecret, String graphqlUrl) {

    Path proposal() {
        return workRoot.resolve("guide.json");
    }

    Path results() {
        return workRoot.resolve("results");
    }
}
