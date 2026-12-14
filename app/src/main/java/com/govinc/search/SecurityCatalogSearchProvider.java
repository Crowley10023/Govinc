package com.govinc.search;

import com.govinc.authorization.AuthorizationService;
import com.govinc.catalog.SecurityCatalogRepository;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/** Security catalogs by name; part of the security framework (administrators and information security managers). */
@Component
class SecurityCatalogSearchProvider implements SearchProvider {

    private final SecurityCatalogRepository repository;
    private final AuthorizationService authorization;

    SecurityCatalogSearchProvider(SecurityCatalogRepository repository, AuthorizationService authorization) {
        this.repository = repository;
        this.authorization = authorization;
    }

    @Override public String type() { return "securityCatalogs"; }
    @Override public String groupLabelKey() { return "search.group.securityCatalogs"; }
    @Override public String icon() { return "book"; }
    @Override public int order() { return 30; }

    @Override
    public boolean isAvailable() {
        return authorization.canAccessSecurityFramework();
    }

    @Override
    public List<SearchHit> search(SearchQuery query, int maxHits) {
        List<SearchHit> candidates = new ArrayList<>();
        for (SecurityCatalogRepository.SearchRow row : repository.findSearchRows()) {
            int score = query.score(row.getName());
            if (score < 0) continue;
            candidates.add(new SearchHit(String.valueOf(row.getId()), row.getName(), row.getRevision(),
                    "/security-catalog/edit?id=" + row.getId(), score));
        }
        return SearchRanking.top(candidates, maxHits, null);
    }

    @Override
    public String listUrl(String query) {
        return "/security-catalog/list";
    }
}
