package com.govinc.search;

import com.govinc.authorization.AuthorizationService;
import com.govinc.user.UserRepository;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Users by name and e-mail; administrators only. */
@Component
class UserSearchProvider implements SearchProvider {

    private final UserRepository repository;
    private final AuthorizationService authorization;

    UserSearchProvider(UserRepository repository, AuthorizationService authorization) {
        this.repository = repository;
        this.authorization = authorization;
    }

    @Override public String type() { return "users"; }
    @Override public String groupLabelKey() { return "search.group.users"; }
    @Override public String icon() { return "user"; }
    @Override public int order() { return 60; }

    @Override
    public boolean isAvailable() {
        return authorization.canAccessConfig();
    }

    @Override
    public List<SearchHit> search(SearchQuery query, int maxHits) {
        List<SearchHit> candidates = new ArrayList<>();
        for (UserRepository.SearchRow row : repository.findSearchRows()) {
            String name = Stream.of(row.getFirstName(), row.getLastName())
                    .filter(s -> s != null && !s.isBlank()).collect(Collectors.joining(" "));
            String title = name.isEmpty() ? row.getEmail() : name;
            int score = query.score(title, row.getEmail());
            if (score < 0) continue;
            candidates.add(new SearchHit(String.valueOf(row.getId()), title, name.isEmpty() ? null : row.getEmail(),
                    "/users/edit/" + row.getId(), score));
        }
        return SearchRanking.top(candidates, maxHits, null);
    }

    @Override
    public String listUrl(String query) {
        return "/users";
    }
}
