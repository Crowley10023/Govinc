package com.govinc.search;

import com.govinc.authorization.AuthorizationService;
import com.govinc.catalog.SecurityControlRepository;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Security controls by reference and name; part of the security framework (administrators and information security managers). */
@Component
class SecurityControlSearchProvider implements SearchProvider {

    private final SecurityControlRepository repository;
    private final AuthorizationService authorization;

    SecurityControlSearchProvider(SecurityControlRepository repository, AuthorizationService authorization) {
        this.repository = repository;
        this.authorization = authorization;
    }

    @Override public String type() { return "securityControls"; }
    @Override public String groupLabelKey() { return "search.group.securityControls"; }
    @Override public String icon() { return "shield"; }
    @Override public int order() { return 40; }

    @Override
    public boolean isAvailable() {
        return authorization.canAccessSecurityFramework();
    }

    @Override
    public List<SearchHit> search(SearchQuery query, int maxHits) {
        List<SearchHit> candidates = new ArrayList<>();
        for (SecurityControlRepository.SearchRow row : repository.findSearchRows()) {
            int score = query.score(row.getReference() != null && !row.getReference().isBlank() ? row.getReference() : row.getName(),
                    row.getReference() != null ? row.getName() : null, row.getDomainName());
            if (score < 0) continue;
            String title = Stream.of(row.getReference(), row.getName())
                    .filter(s -> s != null && !s.isBlank()).collect(Collectors.joining(" - "));
            candidates.add(new SearchHit(String.valueOf(row.getId()), title, row.getDomainName(),
                    "/security-control/edit?id=" + row.getId(), score));
        }
        return SearchRanking.top(candidates, maxHits, null);
    }

    @Override
    public String listUrl(String query) {
        return "/security-control/list";
    }
}
