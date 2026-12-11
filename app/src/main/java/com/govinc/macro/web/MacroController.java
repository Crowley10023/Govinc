package com.govinc.macro.web;

import com.govinc.macro.model.Macro;
import com.govinc.macro.model.MacroStepType;
import com.govinc.macro.service.MacroDraft;
import com.govinc.macro.service.MacroEmailService;
import com.govinc.macro.service.MacroLookupService;
import com.govinc.macro.service.MacroRequestException;
import com.govinc.macro.service.MacroRunService;
import com.govinc.macro.service.MacroService;
import com.govinc.macro.step.EmailContent;
import com.govinc.macro.step.MacroIssue;
import com.govinc.macro.step.MacroLookup;
import com.govinc.macro.step.ResolvedStep;
import com.govinc.macro.step.StepResult;
import com.govinc.user.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code /api/macros} (CR-007 point 1). Managing macros (list all, read, create, update, delete, validate, meta data) is
 * for ADMIN and ISM; {@code visible}, {@code wizard}, {@code preview} and {@code run} are for every user who may
 * perform all steps of the macro (checked on the server, again on every call). CSRF applies to every mutation.
 * Errors are JSON ({@link MacroApiErrors}): 403 not permitted, 404 unknown or hidden, 409 inactive or invalid,
 * 400 malformed request, 422 validation findings.
 */
@RestController
@RequestMapping("/api/macros")
public class MacroController {

    @Autowired
    private MacroApiSupport support;
    @Autowired
    private MacroApiMapper mapper;
    @Autowired
    private MacroRequestParser parser;
    @Autowired
    private MacroService macroService;
    @Autowired
    private MacroRunService runService;
    @Autowired
    private MacroLookupService lookupService;
    @Autowired
    private MacroEmailService emailTexts;

    // ---------------------------------------------------------------- manage (ADMIN, ISM)

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public List<Map<String, Object>> list() {
        support.requireManager();
        return macroService.findAll().stream().map(m -> mapper.managerSummary(m, macroService.validity(m))).toList();
    }

    /** Step types with their fields, limits, icons, modes and placeholders: everything the editor needs. */
    @GetMapping(value = "/meta", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> meta() {
        support.requireManager();
        return mapper.meta();
    }

    @GetMapping(value = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> get(@PathVariable Long id) {
        support.requireManager();
        Macro macro = macroService.find(id);
        return mapper.detail(macro, macroService.validity(macro));
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> create(@RequestBody String body) {
        User user = support.requireManager();
        Macro macro = macroService.create(parser.draft(body), user);
        return ResponseEntity.status(HttpStatus.CREATED).body(mapper.detail(macro, macroService.validity(macro)));
    }

    @PutMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> update(@PathVariable Long id, @RequestBody String body) {
        User user = support.requireManager();
        Macro macro = macroService.update(id, parser.draft(body), user);
        return mapper.detail(macro, macroService.validity(macro));
    }

    /** Deletes the macro and removes it from every personal landing selection. */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        support.requireManager();
        macroService.delete(id);
        return ResponseEntity.noContent().build();
    }

    /** Checks a draft without saving it (the editor body of create/update); {@code 200 {valid, issues}}. */
    @PostMapping(value = "/validate", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> validateDraft(@RequestBody String body) {
        support.requireManager();
        MacroDraft draft = parser.draft(body);
        return validation(macroService.validate(draft, null));
    }

    /** Checks the draft of an existing macro (its own name is not a duplicate). */
    @PostMapping(value = "/{id}/validate", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> validateExisting(@PathVariable Long id, @RequestBody String body) {
        support.requireManager();
        macroService.find(id);
        return validation(macroService.validate(parser.draft(body), id));
    }

    /** Pickers of the editor and the wizard: {@code kind} is one of catalogs, orgUnits, complianceChecks, predecessors, orgServices, users. */
    @GetMapping(value = "/lookups/{kind}", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<Map<String, Object>> lookups(@PathVariable String kind, @RequestParam(required = false) String q,
                                             @RequestParam(required = false) Long catalogId,
                                             @RequestParam(required = false) Long orgUnitId,
                                             @RequestParam(defaultValue = "50") int limit) {
        support.requireLookupAccess();
        MacroLookup lookup = MacroLookup.ofPath(kind);
        if (lookup == null) {
            throw new MacroRequestException(MacroRequestException.Kind.NOT_FOUND, "macro.error.notFound");
        }
        return lookupService.search(lookup, q, catalogId, orgUnitId, limit).stream().map(option -> {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", option.id());
            json.put("label", option.label());
            json.put("parentId", option.parentId());
            json.put("detail", option.detail());
            return json;
        }).toList();
    }

    /** What the pickers may offer to the current user (the button "create org unit"). */
    @GetMapping(value = "/capabilities", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> capabilities() {
        support.requireLookupAccess();
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("createOrgUnit", support.canCreateOrgUnit());
        return json;
    }

    /** Creates an organizational unit for the picker of the create step; returns it as a lookup option. */
    @PostMapping(value = "/orgunits", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> createOrgUnit(@RequestBody String body) {
        support.requireOrgUnitCreation();
        MacroRequestParser.OrgUnitRequest request = parser.orgUnit(body);
        MacroLookupService.Option option = lookupService.createOrgUnit(request.name(), request.parentId());
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", option.id());
        json.put("label", option.label());
        json.put("parentId", option.parentId());
        json.put("detail", option.detail());
        return ResponseEntity.status(HttpStatus.CREATED).body(json);
    }

    // ---------------------------------------------------------------- use (every permitted user)

    /** The active, valid macros the current user may perform in full, ordered by name. */
    @GetMapping(value = "/visible", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<Map<String, Object>> visible() {
        support.requireUser();
        return macroService.visibleForCurrentUser().stream().map(mapper::tile).toList();
    }

    /** The questions the wizard asks (mode ASK/DEFAULT, in order, dependent fields after their parents) and the fixed values. */
    @GetMapping(value = "/{id}/wizard", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> wizard(@PathVariable Long id) {
        support.requireUser();
        return mapper.wizard(runService.accessible(id));
    }

    /** Validates the answers and returns the summary of all values; nothing is created ("Try", last wizard page). */
    @PostMapping(value = "/{id}/preview", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> preview(@PathVariable Long id, @RequestBody(required = false) String body) {
        support.requireUser();
        runService.accessible(id);
        return mapper.preview(runService.preview(id, parser.answers(body)));
    }

    /**
     * The AI draft of the e-mail text of a {@code SEND_EMAIL} step (the preview of the wizard): subject and plain text
     * with the placeholders, written for the assessment the answers would create. Nothing is created or sent.
     */
    @PostMapping(value = "/{id}/email-draft", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> emailDraft(@PathVariable Long id, @RequestBody String body) {
        support.requireUser();
        Macro macro = runService.accessible(id);
        MacroRequestParser.EmailDraftRequest request = parser.emailDraft(body);
        boolean emailStep = macro.getSteps().stream()
                .anyMatch(s -> s.getPosition() == request.step() && s.getType() == MacroStepType.SEND_EMAIL);
        if (!emailStep) {
            throw new MacroRequestException(MacroRequestException.Kind.INVALID, "macro.error.requestMalformed");
        }
        String purpose = EmailContent.PURPOSE_CHECKING.equals(request.purpose()) ? EmailContent.PURPOSE_CHECKING : EmailContent.PURPOSE_ASSESSMENT;
        String assessmentName = macro.getName();
        String catalogName = "";
        for (ResolvedStep step : runService.preview(id, request.answers()).steps()) {
            if (step.type() == MacroStepType.CREATE_ASSESSMENT && step.position() < request.step()) {
                Object name = step.values().get("name");
                assessmentName = name == null ? assessmentName : name.toString();
                catalogName = step.values().get("catalog") instanceof Long catalogId
                        ? lookupService.label(MacroLookup.CATALOG, catalogId).orElse("") : "";
            }
        }
        MacroEmailService.Draft draft = emailTexts.draft(purpose, assessmentName, catalogName);
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("subject", draft.subject());
        json.put("body", draft.body());
        json.put("purpose", purpose);
        return json;
    }

    /** Runs all steps in one transaction: either everything is created or nothing. */
    @PostMapping(value = "/{id}/run", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> run(@PathVariable Long id, @RequestBody(required = false) String body) {
        support.requireUser();
        Macro macro = runService.accessible(id);
        List<StepResult> results = runService.run(id, parser.answers(body));
        return ResponseEntity.status(HttpStatus.CREATED).body(mapper.result(macro, results));
    }

    private Map<String, Object> validation(List<MacroIssue> issues) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("valid", issues.isEmpty());
        json.put("issues", mapper.issues(issues));
        return json;
    }
}
