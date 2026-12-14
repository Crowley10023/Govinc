package com.govinc.assessment.docimport;

import com.govinc.user.ExternalInterviewee;
import com.govinc.user.ExternalIntervieweeRepository;
import com.govinc.user.Role;
import com.govinc.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Free text safeguard and masking of known people (CR-008 section 1.4). */
class PeopleDirectoryTest {

    private PeopleDirectory.Snapshot snapshot;

    private static UserRepository.SearchRow row(String first, String last, String email) {
        UserRepository.SearchRow row = mock(UserRepository.SearchRow.class);
        when(row.getFirstName()).thenReturn(first);
        when(row.getLastName()).thenReturn(last);
        when(row.getEmail()).thenReturn(email);
        when(row.getRole()).thenReturn(Role.ASSESSOR);
        return row;
    }

    @BeforeEach
    void setUp() {
        UserRepository users = mock(UserRepository.class);
        List<UserRepository.SearchRow> rows = List.of(row("Maria", "Gonzalez", "maria.gonzalez@example.com"), row("Lukas", "Brandt", "l.brandt@example.com"));
        when(users.findSearchRows()).thenReturn(rows);
        ExternalIntervieweeRepository externals = mock(ExternalIntervieweeRepository.class);
        when(externals.findAll()).thenReturn(List.of(new ExternalInterviewee("supplier.contact@vendor.example")));
        snapshot = new PeopleDirectory(users, externals).snapshot();
    }

    @Test
    void aFreeTextWithAnEmailAddressIsRefusedWhoseEverItIs() {
        assertThat(snapshot.violation("vendor security contact@unknown.example")).isEqualTo(PeopleDirectory.Violation.EMAIL);
        assertThat(snapshot.violation("see supplier.contact@vendor.example")).isEqualTo(PeopleDirectory.Violation.EMAIL);
    }

    @Test
    void aFreeTextWithTheNameOfAKnownPersonIsRefusedCaseInsensitivelyAsWholeWords() {
        assertThat(snapshot.violation("Acme GmbH maria gonzalez")).isEqualTo(PeopleDirectory.Violation.PERSON);
        assertThat(snapshot.violation("GONZALEZ, Maria")).isEqualTo(PeopleDirectory.Violation.PERSON);
        assertThat(snapshot.violation("brandt")).isEqualTo(PeopleDirectory.Violation.PERSON);
        // a longer word that merely contains a name is fine
        assertThat(snapshot.violation("Brandtstrasse 5 Acme product Mariana")).isNull();
        assertThat(snapshot.violation("Acme Cloud Platform www.acme.example")).isNull();
        assertThat(snapshot.violation("")).isNull();
    }

    @Test
    void namesAndEmailAddressesInCommentsAreMaskedWithNumberedPlaceholdersAndRestored() {
        PeopleDirectory.MaskTable table = new PeopleDirectory.MaskTable();
        String comment = "According to Maria Gonzalez the process exists; ask LUKAS BRANDT or supplier.contact@vendor.example. Maria Gonzalez confirmed.";

        String masked = snapshot.mask(comment, table);

        assertThat(masked).doesNotContain("Gonzalez", "BRANDT", "vendor.example")
                .isEqualTo("According to [person-1] the process exists; ask [person-2] or [person-3]. [person-1] confirmed.");
        assertThat(UpdateRules.restore(masked, table.restoreMap()))
                .isEqualTo("According to Maria Gonzalez the process exists; ask LUKAS BRANDT or supplier.contact@vendor.example. Maria Gonzalez confirmed.");
        // the same person keeps the number across comments of one run
        assertThat(snapshot.mask("Maria Gonzalez again", table)).isEqualTo("[person-1] again");
        assertThat(table.restoreMap()).containsOnlyKeys("[person-1]", "[person-2]", "[person-3]");
    }

    @Test
    void textWithoutPeopleIsLeftAlone() {
        assertThat(snapshot.mask("The backup runs nightly.", new PeopleDirectory.MaskTable())).isEqualTo("The backup runs nightly.");
        assertThat(UpdateRules.restore("x [person-9]", Map.of())).isEqualTo("x [person-9]");
        assertThat(UpdateRules.PLACEHOLDER.matcher("[person-12]").matches()).isTrue();
    }
}
