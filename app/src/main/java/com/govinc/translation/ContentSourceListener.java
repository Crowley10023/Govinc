package com.govinc.translation;

import com.govinc.catalog.SecurityCapability;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityControl;
import com.govinc.catalog.SecurityControlDomain;
import com.govinc.maturity.MaturityAnswer;
import jakarta.persistence.PostPersist;
import jakarta.persistence.PostUpdate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Source-change detection (CR-008 point 5.2): every place that saves catalog content (editors, import, API, seed) goes
 * through JPA, so this entity listener sees the change once. After the transaction commits, the stored translations of
 * the entity are compared with the new text (hash) and the outdated ones become STALE and are queued for re-translation.
 * The listener is created by Spring (field injection); without Spring it does nothing.
 */
public class ContentSourceListener {

    @Autowired(required = false)
    private ObjectProvider<TranslationQueue> queue;

    @PostPersist
    @PostUpdate
    public void saved(Object entity) {
        if (queue == null) return;
        String type;
        Long id;
        Map<String, String> texts = new LinkedHashMap<>();
        if (entity instanceof SecurityControl control) {
            type = TranslationTypes.CONTROL;
            id = control.getId();
            texts.put(TranslationTypes.FIELD_NAME, control.getName());
            texts.put(TranslationTypes.FIELD_DETAIL, control.getDetail());
        } else if (entity instanceof SecurityControlDomain domain) {
            type = TranslationTypes.DOMAIN;
            id = domain.getId();
            texts.put(TranslationTypes.FIELD_NAME, domain.getName());
            texts.put(TranslationTypes.FIELD_DESCRIPTION, domain.getDescription());
        } else if (entity instanceof MaturityAnswer answer) {
            type = TranslationTypes.MATURITY_ANSWER;
            id = answer.getId();
            texts.put(TranslationTypes.FIELD_ANSWER, answer.getAnswer());
            texts.put(TranslationTypes.FIELD_DESCRIPTION, answer.getDescription());
        } else if (entity instanceof SecurityCapability capability) {
            type = TranslationTypes.CAPABILITY;
            id = capability.getId();
            texts.put(TranslationTypes.FIELD_NAME, capability.getName());
            texts.put(TranslationTypes.FIELD_DESCRIPTION, capability.getDescription());
        } else if (entity instanceof SecurityCatalog catalog) {
            type = TranslationTypes.CATALOG;
            id = catalog.getId();
            texts.put(TranslationTypes.FIELD_NAME, catalog.getName());
            texts.put(TranslationTypes.FIELD_DESCRIPTION, catalog.getDescription());
            texts.put(TranslationTypes.FIELD_HEADLINE, catalog.getHeadline());
        } else {
            return;
        }
        if (id == null) return;
        Runnable notify = () -> {
            TranslationQueue target = queue.getIfAvailable();
            if (target != null) target.sourceChangedAsync(type, id, texts);
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    notify.run();
                }
            });
        } else {
            notify.run();
        }
    }
}
