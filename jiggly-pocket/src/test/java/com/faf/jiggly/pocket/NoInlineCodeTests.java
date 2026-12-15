package com.faf.jiggly.pocket;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Guard for every frontend step: scans src/main/resources/static and fails the build if a file
 * contains something the CSP would block (inline code) or something that turns user data into HTML.
 * Plain JUnit, no Spring and no Docker needed.
 */
class NoInlineCodeTests {

    private static final Path STATIC_DIR = Path.of("src/main/resources/static");

    private static final int I = Pattern.CASE_INSENSITIVE;

    /** Forbidden in .html and .svg files. */
    private static final Map<String, Pattern> MARKUP_RULES = Map.of(
            "inline <script> (needs src=)", Pattern.compile("<script\\b(?![^>]*\\bsrc\\s*=)[^>]*>", I),
            "<style> block", Pattern.compile("<style\\b", I),
            "style= attribute", Pattern.compile("\\sstyle\\s*=", I),
            "on...= event handler attribute", Pattern.compile("\\son[a-z]+\\s*=", I),
            "javascript: URL", Pattern.compile("javascript\\s*:", I),
            "file loaded from another site (CDN)",
            Pattern.compile("\\b(?:src|href)\\s*=\\s*[\"']?\\s*(?:https?:)?//", I));

    /** Forbidden in .js files. */
    private static final Map<String, Pattern> SCRIPT_RULES = Map.of(
            "HTML sink (innerHTML/outerHTML/insertAdjacentHTML)",
            Pattern.compile("\\b(?:innerHTML|outerHTML|insertAdjacentHTML)\\b"),
            "document.write", Pattern.compile("\\bdocument\\s*\\.\\s*write(?:ln)?\\b"),
            "eval / new Function", Pattern.compile("\\beval\\s*\\(|\\bnew\\s+Function\\b"),
            "string passed to setTimeout/setInterval",
            Pattern.compile("\\bset(?:Timeout|Interval)\\s*\\(\\s*[\"'`]"),
            "on... attribute set from code", Pattern.compile("setAttribute\\s*\\(\\s*[\"'`]on", I),
            "localStorage/sessionStorage", Pattern.compile("\\b(?:localStorage|sessionStorage)\\b"),
            "console.log", Pattern.compile("\\bconsole\\s*\\.\\s*log\\b"),
            "import from another site (CDN)", Pattern.compile("\\bimport\\b[^;]*[\"'](?:https?:)?//"));

    /** Forbidden in .css files. */
    private static final Map<String, Pattern> STYLE_RULES = Map.of(
            "file loaded from another site (CDN)", Pattern.compile("url\\s*\\(\\s*[\"']?\\s*(?:https?:)?//", I),
            "@import from another site", Pattern.compile("@import\\s+[\"']?\\s*(?:url\\()?\\s*[\"']?(?:https?:)?//", I),
            "CSS expression()", Pattern.compile("expression\\s*\\(", I));

    /** All rule violations in one file, as "file:line: rule". Empty list = file is clean. */
    static List<String> violations(String fileName, String content) {
        var lower = fileName.toLowerCase();
        Map<String, Pattern> rules;
        if (lower.endsWith(".html") || lower.endsWith(".svg")) {
            rules = MARKUP_RULES;
        } else if (lower.endsWith(".js")) {
            rules = SCRIPT_RULES;
        } else if (lower.endsWith(".css")) {
            rules = STYLE_RULES;
        } else {
            return List.of(fileName + ": file type not allowed in static/ (only .html .css .js .svg)");
        }
        var found = new ArrayList<String>();
        var lines = content.split("\\R", -1);
        for (int i = 0; i < lines.length; i++) {
            for (var rule : rules.entrySet()) {
                if (rule.getValue().matcher(lines[i]).find()) {
                    found.add(fileName + ":" + (i + 1) + ": " + rule.getKey());
                }
            }
        }
        return found;
    }

    private static List<Path> staticFiles() throws IOException {
        try (Stream<Path> files = Files.walk(STATIC_DIR)) {
            return files.filter(Files::isRegularFile).sorted().toList();
        }
    }

    @Test
    void staticFolderExistsAndHasAPage() throws IOException {
        assertThat(STATIC_DIR).isDirectory();
        assertThat(staticFiles()).anyMatch(p -> p.toString().endsWith(".html"));
    }

    @Test
    void noInlineCodeOrHtmlSinksInStaticFiles() throws IOException {
        var all = new ArrayList<String>();
        for (var file : staticFiles()) {
            var name = STATIC_DIR.relativize(file).toString().replace('\\', '/');
            all.addAll(violations(name, Files.readString(file, StandardCharsets.UTF_8)));
        }
        assertThat(all).as("forbidden code in static/").isEmpty();
    }

    // ---------- the scanner itself catches what it should (so a green build means something) ----------

    @Test
    void scannerCatchesInlineCodeInHtml() {
        assertThat(violations("a.html", "<script>alert(1)</script>")).hasSize(1);
        assertThat(violations("a.html", "<button onclick=\"go()\">")).hasSize(1);
        assertThat(violations("a.html", "<div style=\"color:red\">")).hasSize(1);
        assertThat(violations("a.html", "<style>p{}</style>")).hasSize(1);
        assertThat(violations("a.html", "<a href=\"javascript:alert(1)\">")).hasSize(1);
        assertThat(violations("a.html", "<script src=\"https://cdn.example.com/x.js\"></script>")).hasSize(1);
        assertThat(violations("a.svg", "<svg onload=\"alert(1)\">")).hasSize(1);
    }

    @Test
    void scannerAllowsTheSafeForms() {
        assertThat(violations("a.html", "<script type=\"module\" src=\"/js/pages/login.js\"></script>")).isEmpty();
        assertThat(violations("a.html", "<link rel=\"stylesheet\" href=\"/css/base.css\">")).isEmpty();
        assertThat(violations("a.js", "node.textContent = file.title;")).isEmpty();
        assertThat(violations("a.js", "button.addEventListener(\"click\", onDelete);")).isEmpty();
        assertThat(violations("a.css", "body { background: var(--bg); }")).isEmpty();
    }

    @Test
    void scannerCatchesHtmlSinksAndStorageInJs() {
        assertThat(violations("a.js", "row.innerHTML = file.title;")).hasSize(1);
        assertThat(violations("a.js", "row.insertAdjacentHTML('beforeend', x);")).hasSize(1);
        assertThat(violations("a.js", "document.write(x);")).hasSize(1);
        assertThat(violations("a.js", "eval(x);")).hasSize(1);
        assertThat(violations("a.js", "setTimeout(\"go()\", 10);")).hasSize(1);
        assertThat(violations("a.js", "el.setAttribute('onclick', x);")).hasSize(1);
        assertThat(violations("a.js", "localStorage.setItem('k', v);")).hasSize(1);
        assertThat(violations("a.js", "console.log(password);")).hasSize(1);
    }

    @Test
    void scannerCatchesExternalCssAndUnknownFileTypes() {
        assertThat(violations("a.css", "@import url(\"https://fonts.example.com/x.css\");")).isNotEmpty();
        assertThat(violations("a.css", "body { background: url(//evil.example/x.png); }")).hasSize(1);
        assertThat(violations("notes.txt", "hello")).hasSize(1);
    }
}
