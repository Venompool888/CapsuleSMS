package io.github.venompool888.capsulesms;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilderFactory;

/**
 * Enforces 100% EN / ZH / RU string & plural parity, placeholder parity, locale config
 * registration, and zero leftover hardcoded CJK UI strings in production Java sources.
 */
public final class StringResourcesParityTest {
    private static final Pattern PLACEHOLDER = Pattern.compile("%\\d+\\$[sd]");
    private static final Pattern CJK = Pattern.compile("[\\u4e00-\\u9fff]");
    private static final Pattern CYRILLIC = Pattern.compile("[\\u0400-\\u04ff]");

    /**
     * Keys intentionally identical or non-Cyrillic in Russian (brand names, native endonyms,
     * punctuation/format templates, technical abbreviations, example URL).
     */
    private static final Set<String> NON_CYRILLIC_RU_KEYS = Set.of(
            "app_name",
            "list_separator",
            "header_back_format",
            "language_english",
            "language_chinese",
            "icon_choice_cd",
            "composer_sim_choice_cd",
            "mms_preview_placeholder",
            "mms_label",
            "cloud_field_server_hint",
            "typography_inbox_sample_1_sender");

    /** Keys intentionally non-CJK in Simplified Chinese (native endonyms, formats, sample number/URL). */
    private static final Set<String> NON_CJK_ZH_KEYS = Set.of(
            "list_separator",
            "header_back_format",
            "language_english",
            "language_russian",
            "icon_choice_cd",
            "composer_sim_choice_cd",
            "cloud_field_server_hint",
            "typography_inbox_sample_1_sender",
            "typography_inbox_sample_3_sender");

    private static final class ParsedResources {
        final Map<String, String> strings;
        final Map<String, Map<String, String>> plurals;

        ParsedResources(Map<String, String> strings, Map<String, Map<String, String>> plurals) {
            this.strings = strings;
            this.plurals = plurals;
        }
    }

    private static File projectFile(String relative) {
        File direct = new File(relative);
        if (direct.exists()) return direct;
        return new File("app/" + relative);
    }

    private static ParsedResources parse(File file) throws Exception {
        assertTrue("Missing resource file: " + file.getAbsolutePath(), file.exists());
        Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file);
        Map<String, String> strings = new LinkedHashMap<>();
        Map<String, Map<String, String>> plurals = new LinkedHashMap<>();
        NodeList children = doc.getDocumentElement().getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node node = children.item(i);
            if ("string".equals(node.getNodeName())) {
                String name = node.getAttributes().getNamedItem("name").getNodeValue();
                assertFalse("Duplicate <string> key in " + file.getPath() + ": " + name,
                        strings.containsKey(name));
                strings.put(name, node.getTextContent() == null ? "" : node.getTextContent());
            } else if ("plurals".equals(node.getNodeName())) {
                String name = node.getAttributes().getNamedItem("name").getNodeValue();
                assertFalse("Duplicate <plurals> key in " + file.getPath() + ": " + name,
                        plurals.containsKey(name));
                Map<String, String> items = new LinkedHashMap<>();
                NodeList itemNodes = node.getChildNodes();
                for (int j = 0; j < itemNodes.getLength(); j++) {
                    Node item = itemNodes.item(j);
                    if ("item".equals(item.getNodeName())) {
                        String quantity = item.getAttributes().getNamedItem("quantity").getNodeValue();
                        assertFalse("Duplicate plural quantity in " + file.getPath() + " " + name + ":" + quantity,
                                items.containsKey(quantity));
                        items.put(quantity, item.getTextContent() == null ? "" : item.getTextContent());
                    }
                }
                plurals.put(name, items);
            }
        }
        return new ParsedResources(strings, plurals);
    }

    private static List<String> placeholders(String value) {
        List<String> result = new ArrayList<>();
        Matcher matcher = PLACEHOLDER.matcher(value);
        while (matcher.find()) result.add(matcher.group());
        Collections.sort(result);
        return result;
    }

    @Test
    public void allLocalesHaveExactStringAndPluralKeyAndPlaceholderParity() throws Exception {
        ParsedResources en = parse(projectFile("src/main/res/values/strings.xml"));
        ParsedResources zh = parse(projectFile("src/main/res/values-zh/strings.xml"));
        ParsedResources ru = parse(projectFile("src/main/res/values-ru/strings.xml"));

        assertTrue("Expected extracted strings in values/strings.xml", en.strings.size() >= 200);
        assertTrue("Expected plural resources in values/strings.xml", en.plurals.size() >= 10);

        assertEquals("ZH string keys must match EN", en.strings.keySet(), zh.strings.keySet());
        assertEquals("RU string keys must match EN", en.strings.keySet(), ru.strings.keySet());
        assertEquals("ZH plural keys must match EN", en.plurals.keySet(), zh.plurals.keySet());
        assertEquals("RU plural keys must match EN", en.plurals.keySet(), ru.plurals.keySet());

        for (Map.Entry<String, String> entry : en.strings.entrySet()) {
            String key = entry.getKey();
            String enVal = entry.getValue();
            String zhVal = zh.strings.get(key);
            String ruVal = ru.strings.get(key);

            assertFalse("Empty EN string: " + key, enVal.isBlank());
            assertFalse("Empty ZH string: " + key, zhVal.isBlank());
            assertFalse("Empty RU string: " + key, ruVal.isBlank());

            for (String marker : new String[]{"TODO", "TBD", "FIXME"}) {
                assertFalse("Untranslated marker in EN " + key, enVal.contains(marker));
                assertFalse("Untranslated marker in ZH " + key, zhVal.contains(marker));
                assertFalse("Untranslated marker in RU " + key, ruVal.contains(marker));
            }

            List<String> expected = placeholders(enVal);
            assertEquals("Format placeholders mismatch in ZH for " + key, expected, placeholders(zhVal));
            assertEquals("Format placeholders mismatch in RU for " + key, expected, placeholders(ruVal));

            if (!"language_chinese".equals(key)) {
                assertFalse("Unexpected CJK in EN string " + key + ": " + enVal,
                        CJK.matcher(enVal).find());
                assertFalse("Unexpected CJK in RU string " + key + ": " + ruVal,
                        CJK.matcher(ruVal).find());
            }
            if (!NON_CJK_ZH_KEYS.contains(key)) {
                assertTrue("Expected Chinese translation in ZH for " + key + ": " + zhVal,
                        CJK.matcher(zhVal).find());
            }
            if (!NON_CYRILLIC_RU_KEYS.contains(key)) {
                assertTrue("Expected Russian translation in RU for " + key + ": " + ruVal,
                        CYRILLIC.matcher(ruVal).find());
            }
        }

        for (Map.Entry<String, Map<String, String>> entry : en.plurals.entrySet()) {
            String key = entry.getKey();
            Map<String, String> enItems = entry.getValue();
            Map<String, String> zhItems = zh.plurals.get(key);
            Map<String, String> ruItems = ru.plurals.get(key);

            assertEquals("EN plural quantities for " + key, Set.of("one", "other"), enItems.keySet());
            assertEquals("ZH plural quantities for " + key, Set.of("other"), zhItems.keySet());
            assertEquals("RU plural quantities for " + key,
                    Set.of("one", "few", "many", "other"), ruItems.keySet());

            List<String> expected = placeholders(enItems.get("other"));
            for (Map.Entry<String, String> item : enItems.entrySet()) {
                assertFalse("Empty EN plural " + key + ":" + item.getKey(), item.getValue().isBlank());
                assertEquals("EN plural placeholder mismatch " + key + ":" + item.getKey(),
                        expected, placeholders(item.getValue()));
            }
            for (Map.Entry<String, String> item : zhItems.entrySet()) {
                assertFalse("Empty ZH plural " + key + ":" + item.getKey(), item.getValue().isBlank());
                assertEquals("ZH plural placeholder mismatch " + key + ":" + item.getKey(),
                        expected, placeholders(item.getValue()));
                assertTrue("Expected Chinese in ZH plural " + key, CJK.matcher(item.getValue()).find());
            }
            for (Map.Entry<String, String> item : ruItems.entrySet()) {
                assertFalse("Empty RU plural " + key + ":" + item.getKey(), item.getValue().isBlank());
                assertEquals("RU plural placeholder mismatch " + key + ":" + item.getKey(),
                        expected, placeholders(item.getValue()));
                assertTrue("Expected Cyrillic in RU plural " + key + ":" + item.getKey(),
                        CYRILLIC.matcher(item.getValue()).find());
            }
        }

        assertEquals("Capsule SMS", en.strings.get("app_name"));
        assertEquals("胶囊短信", zh.strings.get("app_name"));
        assertEquals("Capsule SMS", ru.strings.get("app_name"));
    }

    @Test
    public void localeConfigAndManifestDeclareAllThreeLocales() throws Exception {
        File localesConfig = projectFile("src/main/res/xml/locales_config.xml");
        assertTrue("Missing locales_config.xml", localesConfig.exists());
        String configXml = new String(
                Files.readAllBytes(localesConfig.toPath()), StandardCharsets.UTF_8);
        assertTrue(configXml.contains("android:name=\"en\""));
        assertTrue(configXml.contains("android:name=\"zh-CN\""));
        assertTrue(configXml.contains("android:name=\"ru\""));

        File manifest = projectFile("src/main/AndroidManifest.xml");
        assertTrue("Missing AndroidManifest.xml", manifest.exists());
        String manifestXml = new String(
                Files.readAllBytes(manifest.toPath()), StandardCharsets.UTF_8);
        assertTrue("Manifest must register localeConfig",
                manifestXml.contains("android:localeConfig=\"@xml/locales_config\""));
    }

    @Test
    public void zeroHardcodedCjkStringsOutsideOtpParser() throws IOException {
        File javaRoot = projectFile("src/main/java");
        assertTrue("Missing src/main/java: " + javaRoot.getAbsolutePath(), javaRoot.isDirectory());

        List<String> violations = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(javaRoot.toPath())) {
            List<Path> files = stream
                    .filter(p -> p.toString().endsWith(".java"))
                    .collect(Collectors.toList());
            for (Path file : files) {
                String normalized = file.toString().replace('\\', '/');
                // OtpParser contains multi-language OTP detection keywords/regexes, not UI strings.
                if (normalized.endsWith("/sms/OtpParser.java")) continue;
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++) {
                    String line = lines.get(i);
                    if (CJK.matcher(line).find()) {
                        violations.add(normalized + ":" + (i + 1) + ": " + line.trim());
                    }
                }
            }
        }
        if (!violations.isEmpty()) {
            fail("Found hardcoded CJK strings in production Java sources:\n"
                    + String.join("\n", violations));
        }
    }
}
