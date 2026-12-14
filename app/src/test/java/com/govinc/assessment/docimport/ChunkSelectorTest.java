package com.govinc.assessment.docimport;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ChunkSelectorTest {

    private static List<DocumentChunker.Chunk> chunks() {
        String text = "# Passwords\n" + "Passwords must be rotated and stored in a vault. ".repeat(20)
                + "\n\n# Backup\n" + "Backups are encrypted and restored every quarter. ".repeat(20)
                + "\n\n# Visitors\n" + "Visitors register at the reception desk. ".repeat(20)
                + "\n\n# Incidents\n" + "Security incidents are reported to the incident manager. ".repeat(20);
        return DocumentChunker.chunk(text, 900, 0);
    }

    @Test
    void picksTheChunksThatMatchTheControls() {
        List<DocumentChunker.Chunk> all = chunks();
        List<DocumentChunker.Chunk> selected = ChunkSelector.select(all, List.of("Backup restore encryption"), 1_200);
        assertThat(selected).isNotEmpty();
        assertThat(selected).allSatisfy(c -> assertThat(c.text().toLowerCase()).containsAnyOf("backup", "restored"));
        assertThat(selected.stream().mapToInt(c -> c.text().length()).sum()).isLessThanOrEqualTo(1_200 + 900);
    }

    @Test
    void everyControlOfTheBatchGetsItsOwnChunk() {
        List<DocumentChunker.Chunk> selected = ChunkSelector.select(chunks(), List.of("password vault rotation", "incident manager reporting"), 2_000);
        String all = String.join("\n", selected.stream().map(DocumentChunker.Chunk::text).toList()).toLowerCase();
        assertThat(all).contains("passwords must be rotated").contains("incident manager");
    }

    @Test
    void matchingIsAccentInsensitiveAndKeepsDocumentOrder() {
        List<DocumentChunker.Chunk> all = DocumentChunker.chunk("# Úvod\n" + "Zálohování dat probíhá denně. ".repeat(30) + "\n\n# Hesla\n" + "Politika hesel je povinná. ".repeat(30), 600, 0);
        List<DocumentChunker.Chunk> selected = ChunkSelector.select(all, List.of("zalohovani dat", "politika hesel"), 100_000);
        assertThat(selected).extracting(DocumentChunker.Chunk::index).isSorted();
        assertThat(selected).hasSize(all.size());
    }

    @Test
    void withoutAnyMatchTheStartOfTheDocumentIsUsed() {
        List<DocumentChunker.Chunk> selected = ChunkSelector.select(chunks(), List.of("zzzz qqqq"), 1_000);
        assertThat(selected).isNotEmpty();
        assertThat(selected.get(0).index()).isZero();
    }
}
