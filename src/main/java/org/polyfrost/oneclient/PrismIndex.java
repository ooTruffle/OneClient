package org.polyfrost.oneclient;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.polyfrost.oneclient.BundleUpdater.string;

/**
 * The packwiz files Prism Launcher and its forks keep in mods/.index. They are where the launcher reads a mod's
 * provider from; a jar without one is shown with an unknown provider.
 */
final class PrismIndex {
    static final String DIR = Deleter.INDEX;
    static final String SUFFIX = ".pw.toml";
    /** OneClient on Modrinth. A build of it that is not from there stays unknown, or the launcher would update it to the official one. */
    static final String ONECLIENT = "tk06RdIN";

    /** {@code filename} never ends in .disabled: the launcher looks a switched off jar up by its enabled name. */
    record Entry(String path, String filename, String hashFormat, String hash, String project, boolean locked) {
        boolean describes(Path jar, String sha1) throws IOException {
            if (hash == null || hashFormat == null) return true;
            return switch (hashFormat.toLowerCase(Locale.ROOT)) {
                case "sha1" -> hash.equalsIgnoreCase(sha1);
                case "sha256" -> hash.equalsIgnoreCase(digest(jar, "SHA-256"));
                case "sha512" -> hash.equalsIgnoreCase(digest(jar, "SHA-512"));
                default -> true;
            };
        }
    }

    private PrismIndex() {
    }

    static boolean usedBy(Path game) {
        Path instance = game.getParent();
        return Files.isDirectory(game.resolve(DIR)) || instance != null && Files.isRegularFile(instance.resolve("instance.cfg"));
    }

    static Entry read(String path, String toml) {
        String section = "", filename = null, hashFormat = null, hash = null, project = null;
        boolean locked = false;
        for (String raw : toml.split("\\R")) {
            String line = raw.strip();
            if (line.startsWith("[")) {
                section = line.replaceAll("\\s*#.*$", "").replaceAll("[\\s\"']", "");
                continue;
            }
            int equals = line.indexOf('=');
            if (equals < 0) continue;
            String value = line.substring(equals + 1).strip();
            switch (section + line.substring(0, equals).strip()) {
                case "filename" -> filename = unquote(value);
                case "x-prismlauncher-lock-update" -> locked = value.startsWith("true");
                case "[download]hash-format" -> hashFormat = unquote(value);
                case "[download]hash" -> hash = unquote(value);
                case "[update.modrinth]mod-id" -> project = unquote(value);
                default -> { }
            }
        }
        return new Entry(path, filename, hashFormat, hash, project, locked);
    }

    /** Describes the version's main file when the jar is another build of it. Returns null when the version has no files. */
    static String write(String filename, String sha1, JsonObject version, JsonObject project, boolean locked) {
        JsonObject file = null, main = null;
        if (version.get("files") instanceof JsonArray files) {
            for (JsonElement element : files) {
                JsonObject candidate = element.getAsJsonObject();
                if (candidate.get("hashes") instanceof JsonObject hashes && sha1.equalsIgnoreCase(string(hashes, "sha1"))) file = candidate;
                if (main == null || "true".equals(string(candidate, "primary"))) main = candidate;
            }
        }
        if (file == null) file = main;
        String id = string(version, "id"), projectId = string(version, "project_id");
        if (file == null || id == null || projectId == null || !(file.get("hashes") instanceof JsonObject hashes)) return null;
        String sha512 = string(hashes, "sha512");
        String title = string(project, "title");

        StringBuilder toml = new StringBuilder();
        line(toml, "name", quote(title == null ? filename : title));
        line(toml, "filename", quote(filename));
        line(toml, "side", quote(side(project)));
        line(toml, "x-prismlauncher-loaders", list(version, "loaders"));
        line(toml, "x-prismlauncher-mc-versions", list(version, "game_versions"));
        line(toml, "x-prismlauncher-release-type", quote(string(version, "version_type")));
        line(toml, "x-prismlauncher-version-number", quote(string(version, "version_number")));
        line(toml, "x-prismlauncher-dependencies", dependencies(version));
        if (locked) line(toml, "x-prismlauncher-lock-update", "true");
        toml.append("\n[download]\n");
        line(toml, "mode", quote("url"));
        line(toml, "url", quote(string(file, "url")));
        line(toml, "hash-format", quote(sha512 == null ? "sha1" : "sha512"));
        line(toml, "hash", quote(sha512 == null ? string(hashes, "sha1") : sha512));
        toml.append("\n[update.modrinth]\n");
        line(toml, "mod-id", quote(projectId));
        line(toml, "version", quote(id));
        return toml.toString();
    }

    /** Whether two version numbers name the same release: v1.2.0, 1.2.0 and 1.2.0+mc1.8.9 do, 1.2.0-beta does not. */
    static boolean sameVersion(String one, String other) {
        return one != null && other != null && release(one).equalsIgnoreCase(release(other));
    }

    private static String release(String version) {
        return version.strip().replaceFirst("^[vV](?=\\d)", "").replaceFirst("\\+.*$", "");
    }

    private static void line(StringBuilder toml, String key, String value) {
        toml.append(key).append(" = ").append(value).append('\n');
    }

    private static String side(JsonObject project) {
        boolean client = !"unsupported".equals(string(project, "client_side"));
        boolean server = !"unsupported".equals(string(project, "server_side"));
        return client == server ? "both" : client ? "client" : "server";
    }

    private static String list(JsonObject version, String member) {
        List<String> values = new ArrayList<>();
        if (version.get(member) instanceof JsonArray array) array.forEach(e -> values.add(quote(e.getAsString())));
        return "[" + String.join(", ", values) + "]";
    }

    private static String dependencies(JsonObject version) {
        List<String> tables = new ArrayList<>();
        if (version.get("dependencies") instanceof JsonArray array) {
            for (JsonElement element : array) {
                JsonObject dependency = element.getAsJsonObject();
                String project = string(dependency, "project_id"), type = string(dependency, "dependency_type");
                if (project == null || type == null) continue;
                String pinned = string(dependency, "version_id");
                tables.add("{ addonId = " + quote(project) + ", type = " + quote(type.toUpperCase(Locale.ROOT))
                    + (pinned == null ? "" : ", version = " + quote(pinned)) + " }");
            }
        }
        return "[" + String.join(", ", tables) + "]";
    }

    private static String quote(String value) {
        StringBuilder quoted = new StringBuilder("\"");
        for (char c : (value == null ? "" : value).toCharArray()) {
            if (c == '"' || c == '\\') quoted.append('\\').append(c);
            else if (c < 0x20 || c == 0x7f) quoted.append(String.format("\\u%04x", (int) c));
            else quoted.append(c);
        }
        return quoted.append('"').toString();
    }

    private static String unquote(String value) {
        if (value.isEmpty() || value.charAt(0) != '"' && value.charAt(0) != '\'') return null;
        char quote = value.charAt(0);
        StringBuilder text = new StringBuilder();
        for (int i = 1; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == quote) return text.toString();
            if (c != '\\' || quote == '\'') {
                text.append(c);
                continue;
            }
            if (++i == value.length()) return null;
            char escaped = value.charAt(i);
            int digits = escaped == 'u' ? 4 : escaped == 'U' ? 8 : 0;
            if (digits == 0) {
                // a control character cannot be in a file name or a hash
                if (escaped != '"' && escaped != '\\') return null;
                text.append(escaped);
                continue;
            }
            try {
                text.appendCodePoint(Integer.parseInt(value.substring(i + 1, i + 1 + digits), 16));
            } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
                return null;
            }
            i += digits;
        }
        return null;
    }

    private static String digest(Path jar, String algorithm) throws IOException {
        try (InputStream in = Files.newInputStream(jar)) {
            MessageDigest digest = MessageDigest.getInstance(algorithm);
            byte[] buffer = new byte[65536];
            for (int n; (n = in.read(buffer)) > 0; ) digest.update(buffer, 0, n);
            return Deleter.hex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
