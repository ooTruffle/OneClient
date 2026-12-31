package org.polyfrost.oneclient;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PrismIndexTest {
    private static JsonObject json(String text) {
        return JsonParser.parseString(text.replace('\'', '"')).getAsJsonObject();
    }

    @Test
    void writesWhatPrismReads() {
        JsonObject version = json("{'id':'V','project_id':'P','version_number':'1.2','version_type':'release','loaders':['fabric'],"
            + "'game_versions':['1.21','1.21.1'],'dependencies':[{'project_id':'D','dependency_type':'required'},{'file_name':'x','dependency_type':'embedded'}],"
            + "'files':[{'hashes':{'sha1':'other','sha512':'no'},'url':'no'},{'hashes':{'sha1':'aa','sha512':'bb'},'url':'https://cdn/a%2B1.jar'}]}");
        JsonObject project = json("{'id':'P','slug':'a','client_side':'required','server_side':'unsupported'}");
        project.addProperty("title", "A \"quoted\" \\ mod");
        assertEquals("""
            name = "A \\"quoted\\" \\\\ mod"
            filename = "a+1.jar"
            side = "client"
            x-prismlauncher-loaders = ["fabric"]
            x-prismlauncher-mc-versions = ["1.21", "1.21.1"]
            x-prismlauncher-release-type = "release"
            x-prismlauncher-version-number = "1.2"
            x-prismlauncher-dependencies = [{ addonId = "D", type = "REQUIRED" }]

            [download]
            mode = "url"
            url = "https://cdn/a%2B1.jar"
            hash-format = "sha512"
            hash = "bb"

            [update.modrinth]
            mod-id = "P"
            version = "V"
            """, PrismIndex.write("a+1.jar", "aa", version, project, false));
        String other = PrismIndex.write("own-build.jar", "cc", version, project, false);
        assertTrue(other.contains("filename = \"own-build.jar\"") && other.contains("hash = \"no\""), "another build gets the version's main file");
        assertNull(PrismIndex.write("a.jar", "cc", json("{'id':'V','project_id':'P','files':[]}"), project, false));
    }

    @Test
    void comparesVersionsWithoutTheirDecoration() {
        assertTrue(PrismIndex.sameVersion("0.1.0", "v0.1.0"));
        assertTrue(PrismIndex.sameVersion("1.2.0+c8b8986", "1.2.0"));
        assertFalse(PrismIndex.sameVersion("1.0.0-alpha.11+1.8.9", "v1.0.0"));
        assertFalse(PrismIndex.sameVersion("1.2.0", "1.2.1"));
        assertFalse(PrismIndex.sameVersion("1.2.0", null));
    }

    @Test
    void readsEitherKindOfString() {
        String toml = "filename = %s\r\nname = 'x'\r\n\r\n[download]\r\nhash = 'h'\r\nhash-format = \"sha512\"\r\n\r\n[update.modrinth]\r\nmod-id = 'P'\r\n"
            + "\r\n[[x-prismlauncher-dependencies]]\r\naddonId = 'Q'\r\n";
        PrismIndex.Entry entry = new PrismIndex.Entry("p", "it's [a].jar", "sha512", "h", "P", false);
        assertEquals(entry, PrismIndex.read("p", toml.formatted("\"it's [\\u0061].jar\"")));
        assertNull(PrismIndex.read("p", "not toml").filename());
    }
}
