package com.govinc.search;

import java.util.List;

/**
 * One searchable entity type. Add a type by implementing this interface as a Spring bean; the {@link SearchService}
 * picks it up. A provider decides itself whether the current user may search the type at all
 * ({@link #isAvailable()}) and must only return objects the user may open.
 */
public interface SearchProvider {

    /** Stable machine name of the group, e.g. "assessments". */
    String type();

    /** Message key of the group heading. */
    String groupLabelKey();

    /** Icon name of the GX sprite (without the gx-i- prefix). */
    String icon();

    /** Position of the group in the result list (ascending). */
    int order();

    /** False when the current user must not see this type; the provider is then not queried at all. */
    boolean isAvailable();

    /** Best matches first, authorized for the current user, at most {@code maxHits} entries. */
    List<SearchHit> search(SearchQuery query, int maxHits);

    /** List page for the "show all" link with the query prefilled, or null when the list has no search. */
    default String listUrl(String query) {
        return null;
    }
}
