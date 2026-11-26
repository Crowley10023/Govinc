package com.govinc.search;

import com.govinc.i18n.Messages;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriUtils;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Runs the available {@link SearchProvider}s for the current user and assembles the grouped result. */
@Service
public class SearchService {

    private static final Logger log = LoggerFactory.getLogger(SearchService.class);

    public record Group(String type, String label, String icon, List<SearchHit> hits, boolean more, String showAllUrl) {
    }

    public record Result(String query, List<Group> groups) {
    }

    private final List<SearchProvider> providers;
    private final Messages msg;
    private final int minChars;
    private final int maxLength;
    private final int defaultLimit;
    private final int maxLimit;

    public SearchService(List<SearchProvider> providers, Messages msg,
                         @Value("${app.search.min-chars:2}") int minChars,
                         @Value("${app.search.max-length:100}") int maxLength,
                         @Value("${app.search.max-per-group:5}") int defaultLimit,
                         @Value("${app.search.max-per-group-limit:20}") int maxLimit) {
        this.providers = providers.stream().sorted(Comparator.comparingInt(SearchProvider::order)).toList();
        this.msg = msg;
        this.minChars = Math.max(1, minChars);
        this.maxLength = Math.max(this.minChars, maxLength);
        this.defaultLimit = Math.max(1, defaultLimit);
        this.maxLimit = Math.max(this.defaultLimit, maxLimit);
    }

    public int maxLength() {
        return maxLength;
    }

    public SearchQuery parse(String input) {
        return SearchQuery.of(input);
    }

    @Transactional(readOnly = true)
    public Result search(SearchQuery query, Integer requestedLimit) {
        List<Group> groups = new ArrayList<>();
        if (query.isEmpty() || query.length() < minChars) return new Result(query.raw(), groups);
        int limit = requestedLimit == null ? defaultLimit : Math.max(1, Math.min(requestedLimit, maxLimit));

        for (SearchProvider provider : providers) {
            try {
                if (!provider.isAvailable()) continue;
                // one more than shown, to know whether a "show all" link is useful
                List<SearchHit> hits = provider.search(query, limit + 1);
                if (hits.isEmpty()) continue;
                boolean more = hits.size() > limit;
                List<SearchHit> shown = more ? hits.subList(0, limit) : hits;
                String listUrl = provider.listUrl(UriUtils.encodeQueryParam(query.raw(), StandardCharsets.UTF_8));
                groups.add(new Group(provider.type(), msg.get(provider.groupLabelKey()), provider.icon(), shown, more,
                        more ? listUrl : null));
            } catch (RuntimeException e) {
                // a failing type must not take the other groups down
                log.warn("Search provider '{}' failed: {}", provider.type(), e.toString());
            }
        }
        return new Result(query.raw(), groups);
    }
}
