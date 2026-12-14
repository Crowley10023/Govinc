package com.govinc.assessment.docimport;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DocumentChunkerTest {

    private static String section(String heading, int paragraphs, String word) {
        StringBuilder sb = new StringBuilder("# ").append(heading).append("\n");
        for (int i = 0; i < paragraphs; i++) {
            sb.append((word + " ").repeat(40).trim()).append(".\n\n");
        }
        return sb.toString();
    }

    @Test
    void splitsAlongHeadingsAndKeepsEveryCharacter() {
        String text = section("Access control", 6, "access") + section("Backup", 6, "backup") + section("Incident response", 6, "incident");
        List<DocumentChunker.Chunk> chunks = DocumentChunker.chunk(text, 600, 0);

        assertThat(chunks.size()).isGreaterThan(3);
        assertThat(chunks).allSatisfy(c -> assertThat(c.text().length()).isLessThan(900));
        String joined = String.join("\n", chunks.stream().map(DocumentChunker.Chunk::text).toList());
        assertThat(joined).contains("access access").contains("backup backup").contains("incident incident");
        // a heading starts its own chunk; no chunk mixes two sections
        assertThat(chunks.stream().anyMatch(c -> c.text().startsWith("# Backup"))).isTrue();
        assertThat(chunks).allSatisfy(c -> assertThat(c.text().lines().filter(l -> l.startsWith("# ")).count()).isLessThanOrEqualTo(1));
    }

    @Test
    void chunksWithoutHeadingKnowTheirSectionAndPage() {
        String text = "[Page 1]\n# Passwords\n" + ("password rule text. ".repeat(60)) + "\n\n[Page 2]\n" + ("more about passwords. ".repeat(60));
        List<DocumentChunker.Chunk> chunks = DocumentChunker.chunk(text, 500, 0);
        DocumentChunker.Chunk last = chunks.get(chunks.size() - 1);
        assertThat(last.text()).contains("[Page 2]").contains("# Passwords");
    }

    @Test
    void neighbouringChunksOverlap() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 40; i++) text.append("Sentence number ").append(i).append(" of the long paragraph. ");
        List<DocumentChunker.Chunk> chunks = DocumentChunker.chunk(text.toString(), 400, 100);
        assertThat(chunks.size()).isGreaterThan(2);
        for (int i = 1; i < chunks.size(); i++) {
            String previous = chunks.get(i - 1).text();
            String tail = previous.substring(Math.max(0, previous.length() - 60));
            String lastWords = tail.substring(tail.indexOf(' ') + 1);
            assertThat(chunks.get(i).text()).contains(lastWords.substring(0, Math.min(25, lastWords.length())));
        }
    }

    @Test
    void ownCharactersApproximateTheDocumentLength() {
        String text = section("A", 20, "alpha") + section("B", 20, "beta");
        List<DocumentChunker.Chunk> chunks = DocumentChunker.chunk(text, 1000, 200);
        long own = chunks.stream().mapToLong(DocumentChunker.Chunk::ownChars).sum();
        assertThat(own).isBetween((long) (text.length() * 0.9), (long) (text.length() * 1.1));
    }

    @Test
    void emptyTextGivesNoChunks() {
        assertThat(DocumentChunker.chunk("  \n ", 1000, 100)).isEmpty();
    }
}
