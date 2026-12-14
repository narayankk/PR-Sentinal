package com.prsentinel.client.jira;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

/**
 * Converts Jira's Atlassian Document Format (ADF, used by REST API v3 for rich-text fields) into the plain text that
 * {@link com.prsentinel.service.AcceptanceCriteriaExtractor} reads:
 * <pre>
 *  heading (level 2)        →  "## Acceptance Criteria"
 *  paragraph                →  its text, followed by a blank line
 *  orderedList / bulletList →  "1. item" / "- item", one line per item; nested lists indented by three spaces;
 *                              further paragraphs of an item become indented continuation lines
 *  hardBreak                →  line break
 *  mention, emoji, status, inline card → their display text or URL
 *  code block, table, panel, quote     →  their text (table cells separated by " | ")
 * </pre>
 * Formatting marks (bold, links, ...) are dropped; only the text is kept. A plain string (REST API v2, or a plain
 * text custom field) is returned unchanged.
 */
final class AdfText {

    private static final String NESTED_INDENT = "   ";

    private AdfText() {
    }

    /** @return the text, or {@code null} for a missing or null field */
    static String toText(JsonNode field) {
        if (field == null || field.isNull() || field.isMissingNode()) {
            return null;
        }
        if (field.isTextual()) {
            return field.asText();
        }
        List<String> lines = new ArrayList<>();
        blocks(field.has("content") ? field.get("content") : field, "", lines);
        return String.join("\n", lines).strip();
    }

    private static void blocks(JsonNode content, String indent, List<String> lines) {
        for (JsonNode block : content) {
            block(block, indent, lines);
        }
    }

    private static void block(JsonNode node, String indent, List<String> lines) {
        switch (node.path("type").asText()) {
            case "paragraph" -> {
                add(lines, indent, indent, inline(node));
                lines.add("");
            }
            case "heading" -> {
                int level = Math.max(1, Math.min(6, node.path("attrs").path("level").asInt(1)));
                lines.add(indent + "#".repeat(level) + " " + inline(node));
                lines.add("");
            }
            case "bulletList", "orderedList" -> {
                list(node, indent, lines);
                lines.add("");
            }
            case "codeBlock" -> {
                add(lines, indent, indent, inline(node));
                lines.add("");
            }
            case "table" -> {
                for (JsonNode row : node.path("content")) {
                    List<String> cells = new ArrayList<>();
                    row.path("content").forEach(cell -> cells.add(flat(cell)));
                    lines.add(indent + String.join(" | ", cells));
                }
                lines.add("");
            }
            case "rule" -> lines.add("");
            default -> { // panel, blockquote, expand, ... : their content; unknown inline-like nodes: their text
                if (node.has("content") && node.get("content").isArray() && hasBlocks(node.get("content"))) {
                    blocks(node.get("content"), indent, lines);
                } else {
                    String text = inline(node);
                    if (!text.isBlank()) {
                        add(lines, indent, indent, text);
                        lines.add("");
                    }
                }
            }
        }
    }

    private static void list(JsonNode list, String indent, List<String> lines) {
        boolean ordered = "orderedList".equals(list.path("type").asText());
        int number = list.path("attrs").path("order").asInt(1);
        for (JsonNode item : list.path("content")) {
            String marker = ordered ? (number++) + "." : "-";
            String continuation = indent + " ".repeat(marker.length() + 1);
            boolean first = true;
            for (JsonNode child : item.path("content")) {
                String type = child.path("type").asText();
                if (type.equals("bulletList") || type.equals("orderedList")) {
                    list(child, indent + NESTED_INDENT, lines);
                } else {
                    String text = flat(child);
                    if (text.isBlank()) {
                        continue;
                    }
                    add(lines, first ? indent + marker + " " : continuation, continuation, text);
                    first = false;
                }
            }
        }
    }

    /** Adds text that may contain line breaks: the first line with one prefix, the others with another. */
    private static void add(List<String> lines, String firstPrefix, String otherPrefix, String text) {
        String[] parts = text.split("\n", -1);
        for (int i = 0; i < parts.length; i++) {
            lines.add((i == 0 ? firstPrefix : otherPrefix) + parts[i].strip());
        }
    }

    /** All text of a node on one line (for list items and table cells). */
    private static String flat(JsonNode node) {
        List<String> lines = new ArrayList<>();
        block(node, "", lines);
        return String.join(" ", lines.stream().map(String::strip).filter(line -> !line.isEmpty()).toList());
    }

    private static String inline(JsonNode node) {
        StringBuilder text = new StringBuilder();
        for (JsonNode child : node.path("content")) {
            switch (child.path("type").asText()) {
                case "text" -> text.append(child.path("text").asText());
                case "hardBreak" -> text.append('\n');
                case "mention", "emoji", "status" -> text.append(firstNonBlank(child.path("attrs").path("text").asText(),
                        child.path("attrs").path("shortName").asText()));
                case "inlineCard" -> text.append(child.path("attrs").path("url").asText());
                default -> text.append(child.has("text") ? child.path("text").asText() : inline(child));
            }
        }
        return text.toString();
    }

    private static boolean hasBlocks(JsonNode content) {
        for (JsonNode child : content) {
            String type = child.path("type").asText();
            if (!type.equals("text") && !type.equals("hardBreak") && !type.equals("mention") && !type.equals("emoji")
                    && !type.equals("status") && !type.equals("inlineCard")) {
                return true;
            }
        }
        return false;
    }

    private static String firstNonBlank(String first, String second) {
        return first.isBlank() ? second : first;
    }
}
