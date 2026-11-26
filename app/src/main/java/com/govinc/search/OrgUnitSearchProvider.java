package com.govinc.search;

import com.govinc.authorization.AuthorizationService;
import com.govinc.organization.OrgUnitRepository;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Organization units by name and team leader; same audience as the org unit list ({@code canViewOrgUnits}). */
@Component
class OrgUnitSearchProvider implements SearchProvider {

    private final OrgUnitRepository repository;
    private final AuthorizationService authorization;

    OrgUnitSearchProvider(OrgUnitRepository repository, AuthorizationService authorization) {
        this.repository = repository;
        this.authorization = authorization;
    }

    @Override public String type() { return "orgUnits"; }
    @Override public String groupLabelKey() { return "search.group.orgUnits"; }
    @Override public String icon() { return "sitemap"; }
    @Override public int order() { return 20; }

    @Override
    public boolean isAvailable() {
        return authorization.canViewOrgUnits();
    }

    @Override
    public List<SearchHit> search(SearchQuery query, int maxHits) {
        List<SearchHit> candidates = new ArrayList<>();
        for (OrgUnitRepository.SearchRow row : repository.findSearchRows()) {
            String leader = Stream.of(row.getLeaderFirstName(), row.getLeaderLastName())
                    .filter(s -> s != null && !s.isBlank()).collect(Collectors.joining(" "));
            int score = query.score(row.getName(), leader);
            if (score < 0) continue;
            candidates.add(new SearchHit(String.valueOf(row.getId()), row.getName(), leader,
                    "/orgunits/tree-view/" + row.getId(), score));
        }
        return SearchRanking.top(candidates, maxHits, null);
    }

    @Override
    public String listUrl(String query) {
        return "/orgunits/list?q=" + query;
    }
}
