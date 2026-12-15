package de.kreiscraft.modules.api.routes;

import static org.assertj.core.api.Assertions.assertThat;

import de.kreiscraft.modules.api.ResourcePack;
import io.javalin.Javalin;
import io.javalin.testtools.JavalinTest;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

class ResourcePackRoutesTest {

    @Test
    void servedPackMatchesTheHashSentToPlayers() {
        ResourcePack pack = ResourcePack.load(getClass().getClassLoader());
        var app = Javalin.create();
        ResourcePackRoutes.register(app, pack);

        JavalinTest.test(app, (server, client) -> {
            try (var response = client.get("/resource-pack.zip")) {
                assertThat(response.code()).isEqualTo(200);
                assertThat(response.header("Content-Type")).startsWith("application/zip");
                byte[] body = response.body().bytes();
                assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(body)))
                        .isEqualTo(pack.sha1());
            }
        });
    }
}
