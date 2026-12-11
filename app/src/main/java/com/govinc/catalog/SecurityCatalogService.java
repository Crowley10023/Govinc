package com.govinc.catalog;

import java.util.List;
import java.util.Optional;
import java.util.HashSet;
import java.util.ArrayList;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SecurityCatalogService {
    @Autowired
    private SecurityCatalogRepository repository;

    @Autowired
    private SecurityControlService securityControlService;

    @Autowired
    private com.govinc.assessment.AssessmentRepository assessmentRepository;

    @Autowired
    private com.govinc.i18n.Messages msg;

    @Autowired(required = false)
    private com.govinc.translation.TranslationQueue translationQueue;

    public List<SecurityCatalog> findAll() {
        return repository.findAll();
    }

    public Optional<SecurityCatalog> findById(Long id) {
        return repository.findById(id);
    }

    public SecurityCatalog save(SecurityCatalog catalog) {
        String prompt = catalog.getAiSummaryPrompt();
        catalog.setAiSummaryPrompt(prompt == null || prompt.isBlank() ? null : prompt.strip());
        if (catalog.getId() != null) {
            Optional<SecurityCatalog> existingOpt = repository.findById(catalog.getId());
            if (existingOpt.isPresent()) {
                SecurityCatalog existing = existingOpt.get();
                existing.setName(catalog.getName());
                existing.setDescription(catalog.getDescription());
                existing.setRevision(catalog.getRevision());
                existing.setHeadline(catalog.getHeadline());
                existing.setReportInstructions(catalog.getReportInstructions());
                existing.setAiSummaryPrompt(catalog.getAiSummaryPrompt());
                existing.setVersionManaged(catalog.isVersionManaged());
                existing.setQualifiedFeedbackEnabled(catalog.isQualifiedFeedbackEnabled());
                existing.setCiaEnabled(catalog.isCiaEnabled());
                existing.setSecurityControls(new HashSet<>(catalog.getSecurityControls()));
                // Fix: set maturity model, too
                existing.setMaturityModel(catalog.getMaturityModel());
                return notifyChanged(repository.save(existing));
            }
        }
        // New entity, or not found by ID -- proceed as new
        return notifyChanged(repository.save(catalog));
    }

    /** CR-008 point 5: new or changed catalog content is translated afterwards into the languages kept up to date for the catalog. */
    private SecurityCatalog notifyChanged(SecurityCatalog saved) {
        if (translationQueue != null && saved != null) translationQueue.catalogChanged(saved.getId());
        return saved;
    }

    /** Sets the language the catalog content is written in; null or blank clears it (nothing is translated then). */
    public void setSourceLanguage(Long catalogId, String language) {
        String code = com.govinc.translation.TranslationTypes.normalizeLanguage(language);
        repository.updateSourceLanguage(catalogId, code);
        notifyChangedById(catalogId);
    }

    private void notifyChangedById(Long catalogId) {
        if (translationQueue != null) translationQueue.catalogChanged(catalogId);
    }

    @Transactional
    public void deleteById(Long id) {
        SecurityCatalogDeletionResult result = deleteByIdWithResult(id, false);
        if (!result.isSuccess()) {
            throw new RuntimeException(result.getMessage());
        }
    }

    @Transactional
    public void deleteById(Long id, boolean deleteAssociatedControls) {
        SecurityCatalogDeletionResult result = deleteByIdWithResult(id, deleteAssociatedControls);
        if (!result.isSuccess()) {
            throw new RuntimeException(result.getMessage());
        }
    }

    @Transactional
    public SecurityCatalogDeletionResult deleteByIdWithResult(Long id, boolean deleteAssociatedControls) {
        SecurityCatalogDeletionResult result = new SecurityCatalogDeletionResult();
        result.useMessages(msg);
        
        try {
            // Check if there are assessments using this catalog
            long assessmentCount = assessmentRepository.countBySecurityCatalogId(id);
            if (assessmentCount > 0) {
                result.setSuccess(false);
                result.setConflict(true);
                result.setMessage(msg.getOrDefault("srv.catalog.catalog.inUseByAssessments",
                    "Cannot delete security catalog: {0} assessment(s) are using this catalog. " +
                    "Please remove or reassign these assessments first.", String.valueOf(assessmentCount))
                );
                return result;
            }

            Optional<SecurityCatalog> catalogOpt = repository.findById(id);
            if (!catalogOpt.isPresent()) {
                result.setSuccess(false);
                result.setMessage(msg.getOrDefault("srv.catalog.catalog.notFound", "Security catalog not found"));
                return result;
            }
            
            SecurityCatalog catalog = catalogOpt.get();
            
            if (deleteAssociatedControls && !catalog.getSecurityControls().isEmpty()) {
                // Create a copy of controls to avoid modification during iteration
                List<SecurityControl> controlsToProcess = new ArrayList<>(catalog.getSecurityControls());
                
                // Only delete controls that are ONLY used by this catalog
                for (SecurityControl control : controlsToProcess) {
                    // Check if this control is used by other catalogs (excluding current catalog)
                    long otherCatalogCount = control.getSecurityCatalogs().stream()
                        .filter(cat -> !cat.getId().equals(id))
                        .count();
                    
                    if (otherCatalogCount == 0) {
                        // Control is only used by this catalog, safe to delete
                        try {
                            // First remove from current catalog to avoid constraint issues
                            catalog.getSecurityControls().remove(control);
                            control.getSecurityCatalogs().remove(catalog);
                            
                            securityControlService.deleteById(control.getId());
                            result.addControlDeleted(control.getName());
                        } catch (DataIntegrityViolationException e) {
                            result.addWarning(msg.getOrDefault("srv.catalog.catalog.controlReferenced",
                                "Could not delete security control ''{0}'': Control is referenced by other entities (assessments, etc.). Skipping deletion.",
                                control.getName()));
                            result.addControlSkipped(control.getName());
                        } catch (Exception e) {
                            result.addWarning(msg.getOrDefault("srv.catalog.catalog.controlDeleteFailed",
                                "Could not delete security control ''{0}'': {1}", control.getName(), e.getMessage()));
                            result.addControlSkipped(control.getName());
                        }
                    } else {
                        // Control is used by other catalogs, don't delete - just remove association
                        catalog.getSecurityControls().remove(control);
                        control.getSecurityCatalogs().remove(catalog);
                        result.addControlSkipped(control.getName());
                    }
                }
                
                // Save catalog with updated associations
                repository.save(catalog);
            } else {
                // Just clear the associations without deleting the controls
                if (!catalog.getSecurityControls().isEmpty()) {
                    // Properly remove bidirectional associations
                    List<SecurityControl> controlsToRemove = new ArrayList<>(catalog.getSecurityControls());
                    for (SecurityControl control : controlsToRemove) {
                        catalog.getSecurityControls().remove(control);
                        control.getSecurityCatalogs().remove(catalog);
                    }
                    repository.save(catalog);
                }
            }
            
            // Now delete the catalog
            repository.deleteById(id);
            result.setSuccess(true);
            
            // Create appropriate success message
            if (deleteAssociatedControls) {
                if (result.getControlsSkipped().isEmpty() && result.getControlsDeleted().isEmpty()) {
                    result.setMessage(msg.getOrDefault("srv.catalog.catalog.deletedNoControls", "Security catalog deleted successfully (no controls were assigned)"));
                } else if (result.getControlsSkipped().isEmpty()) {
                    result.setMessage(msg.getOrDefault("srv.catalog.catalog.deletedWithControls", "Security catalog and all associated controls deleted successfully"));
                } else {
                    result.setMessage(msg.getOrDefault("srv.catalog.catalog.deletedControlsPreserved", "Security catalog deleted successfully. Some controls were preserved because they are used by other catalogs"));
                }
            } else {
                result.setMessage(msg.getOrDefault("srv.catalog.catalog.deleted", "Security catalog deleted successfully"));
            }
            
        } catch (DataIntegrityViolationException e) {
            result.setSuccess(false);
            String detailedError;
            if (e.getMessage().toLowerCase().contains("foreign key") || e.getMessage().toLowerCase().contains("constraint")) {
                result.setConflict(true);
                detailedError = msg.getOrDefault("srv.catalog.catalog.constraintReferenced",
                    "Cannot delete security catalog due to database constraints. " +
                    "This catalog is still referenced by other entities (assessments, controls, etc.). " +
                    "Please remove or reassign these references first.");
            } else {
                detailedError = msg.getOrDefault("srv.catalog.catalog.constraintViolation",
                    "Cannot delete security catalog due to database constraints. Database constraint violation: {0}", e.getMessage());
            }
            result.setMessage(detailedError);
        } catch (Exception e) {
            result.setSuccess(false);
            result.setMessage(msg.getOrDefault("srv.catalog.catalog.deleteFailed", "Failed to delete security catalog: {0}", e.getMessage()));
            result.addWarning(msg.getOrDefault("srv.catalog.catalog.unexpectedError", "Unexpected error: {0}", e.getClass().getSimpleName()));
        }
        
        return result;
    }
}