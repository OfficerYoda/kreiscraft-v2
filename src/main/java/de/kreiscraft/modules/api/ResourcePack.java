package de.kreiscraft.modules.api;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** The resource pack bundled into the plugin jar by the {@code resourcePackZip} Gradle task. */
public record ResourcePack(byte[] bytes, String sha1) {

    private static final String RESOURCE = "resource-pack.zip";

    public static ResourcePack load(ClassLoader loader) {
        try (InputStream in = loader.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException(RESOURCE + " is missing from the plugin jar");
            }
            byte[] bytes = in.readAllBytes();
            return new ResourcePack(bytes, HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(bytes)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
