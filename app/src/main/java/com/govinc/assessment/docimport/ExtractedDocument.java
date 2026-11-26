package com.govinc.assessment.docimport;

/** Text of an uploaded document with its structure markers ("# Heading", "[Page n]", "# Sheet: name"). {@code pages} is -1 when unknown. */
public record ExtractedDocument(String text, int pages) {
}
