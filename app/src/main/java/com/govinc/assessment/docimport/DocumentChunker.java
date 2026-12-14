package com.govinc.assessment.docimport;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Splits a document into overlapping chunks along headings and paragraphs. Every chunk knows the section heading and
 * page it belongs to (added as a marker line when the chunk does not start with one), so the AI can cite a source even
 * when only a few chunks of a long document are sent.
 */
public final class DocumentChunker {

    /** {@code ownChars} is the number of characters the chunk contributes without its overlap prefix. */
    public record Chunk(int index, String text, int ownChars) {
    }

    private static final Pattern HEADING_LINE = Pattern.compile("^(#{1,6} .+|\\[Page \\d+])$");
    private static final Pattern PAGE_LINE = Pattern.compile("^\\[Page \\d+]$");

    private DocumentChunker() {
    }

    public static List<Chunk> chunk(String text, int chunkChars, int overlapChars) {
        List<Chunk> chunks = new ArrayList<>();
        if (text == null || text.isBlank()) return chunks;
        int size = Math.max(200, chunkChars);
        int overlap = Math.max(0, Math.min(overlapChars, size / 2));

        List<String> blocks = blocks(text, size);
        StringBuilder current = new StringBuilder();
        int currentOwn = 0;
        String lastChunkTail = "";
        String heading = "";
        String page = "";
        String chunkHeading = "";
        String chunkPage = "";

        for (String block : blocks) {
            String firstLine = block.lines().findFirst().orElse("");
            boolean isHeading = HEADING_LINE.matcher(firstLine).matches();
            boolean isPage = PAGE_LINE.matcher(firstLine).matches();
            if (current.length() > 0 && current.length() + block.length() + 2 > size) {
                chunks.add(emit(chunks.size(), current.toString(), currentOwn, chunkHeading, chunkPage));
                lastChunkTail = tail(current.toString(), overlap);
                current.setLength(0);
                currentOwn = 0;
                if (!lastChunkTail.isEmpty()) current.append(lastChunkTail);
                chunkHeading = heading;
                chunkPage = page;
            }
            if (current.length() == 0) {
                chunkHeading = heading;
                chunkPage = page;
            }
            if (current.length() > 0) current.append("\n\n");
            current.append(block);
            currentOwn += block.length() + 2;
            if (isPage) page = firstLine;
            else if (isHeading) heading = firstLine;
            // headings inside a block (a block can hold a heading line followed by text)
            for (String line : (Iterable<String>) block.lines()::iterator) {
                if (PAGE_LINE.matcher(line).matches()) page = line;
                else if (line.startsWith("#") && HEADING_LINE.matcher(line).matches()) heading = line;
            }
        }
        if (current.length() > 0 && currentOwn > 0) {
            chunks.add(emit(chunks.size(), current.toString(), currentOwn, chunkHeading, chunkPage));
        }
        return chunks;
    }

    /** Paragraph blocks; a heading starts a new block; blocks longer than the chunk size are cut at sentence or word ends. */
    private static List<String> blocks(String text, int size) {
        List<String> blocks = new ArrayList<>();
        StringBuilder block = new StringBuilder();
        for (String line : text.split("\n", -1)) {
            boolean heading = HEADING_LINE.matcher(line).matches();
            boolean blank = line.isBlank();
            if ((blank || heading) && block.length() > 0) {
                flush(blocks, block, size);
            }
            if (!blank) {
                if (block.length() > 0) block.append('\n');
                block.append(line);
            }
        }
        flush(blocks, block, size);
        return blocks;
    }

    private static void flush(List<String> blocks, StringBuilder block, int size) {
        if (block.length() == 0) return;
        String value = block.toString();
        block.setLength(0);
        while (value.length() > size) {
            int cut = cutPoint(value, size);
            blocks.add(value.substring(0, cut).strip());
            value = value.substring(cut).strip();
        }
        if (!value.isEmpty()) blocks.add(value);
    }

    private static int cutPoint(String value, int size) {
        int limit = Math.min(size, value.length());
        int sentence = Math.max(value.lastIndexOf(". ", limit), Math.max(value.lastIndexOf(".\n", limit), value.lastIndexOf("\n", limit)));
        if (sentence > size / 2) return sentence + 1;
        int space = value.lastIndexOf(' ', limit);
        return space > size / 2 ? space + 1 : limit;
    }

    private static String tail(String text, int overlap) {
        if (overlap <= 0 || text.length() <= overlap) return overlap <= 0 ? "" : text;
        int start = text.length() - overlap;
        int space = text.indexOf(' ', start);
        return space > 0 && space < text.length() - 1 ? text.substring(space + 1) : text.substring(start);
    }

    private static Chunk emit(int index, String body, int own, String heading, String page) {
        StringBuilder text = new StringBuilder();
        String first = body.lines().findFirst().orElse("");
        boolean startsWithHeading = HEADING_LINE.matcher(first).matches();
        if (!startsWithHeading) {
            if (!page.isEmpty()) text.append(page).append('\n');
            if (!heading.isEmpty()) text.append(heading).append('\n');
        }
        text.append(body);
        return new Chunk(index, text.toString(), Math.min(own, body.length()));
    }
}
