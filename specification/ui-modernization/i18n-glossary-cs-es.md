# Translation glossary: Czech (cs) and neutral Spanish (es)

Part of [CR-005](../changeRequests/CR-005-languages-czech-spanish.md). The glossary is given to the AI with every translation batch and
to the consistency pass, so that the same term is always translated the same way. English, German and French are shown as
reference (the existing bundles `messages_de.properties` and `messages_fr.properties` are the terminology source for those languages).

Rules for both languages:

- Formal address (Czech "vy", Spanish "usted"-neutral phrasing, mostly imperative or infinitive forms in buttons and labels).
- Spanish is neutral written Spanish: no regional vocabulary or idioms (for example avoid "ordenador", "móvil", "vale", "vosotros" forms). Prefer "correo electrónico" for e-mail.
- Do not build sentences from fragments. Keep placeholders (`{0}`, `{1}`), HTML entities and `\n` exactly as in English.
- Count messages use neutral wording ("Organizační jednotky: {0}", "Unidades organizativas: {0}") so that no plural forms are needed (Czech has three plural forms).
- Product, technology and format names stay unchanged (Govinc, Excel, Word, PDF, CSV, OpenAI, Ollama, Keycloak, Azure, SSO, API, URL, JSON, XLSX).
- Keyboard keys and shortcuts stay (`Ctrl K`).

| English | German (ref.) | French (ref.) | Czech (cs) | Spanish (es) |
| --- | --- | --- | --- | --- |
| assessment | Assessment | évaluation | posouzení | evaluación |
| security control | Sicherheits-Control | contrôle de sécurité | bezpečnostní kontrola | control de seguridad |
| security control domain / domain | Control-Domäne / Domäne | domaine de contrôle | doména bezpečnostních kontrol / doména | dominio de controles de seguridad / dominio |
| security catalog / catalog | Sicherheitskatalog / Katalog | catalogue de sécurité / catalogue | katalog bezpečnostních kontrol / katalog | catálogo de seguridad / catálogo |
| maturity model | Reifegradmodell | modèle de maturité | model zralosti | modelo de madurez |
| maturity answer | Reifegrad-Antwort | réponse de maturité | odpověď zralosti | respuesta de madurez |
| maturity level | Reifegrad | niveau de maturité | úroveň zralosti | nivel de madurez |
| organization unit | Organisationseinheit | unité organisationnelle | organizační jednotka | unidad organizativa |
| org service | Org-Service | service organisationnel | organizační služba | servicio organizativo |
| capability / security capability | Fähigkeit / Capability | capacité | schopnost (bezpečnostní schopnost) | capacidad (capacidad de seguridad) |
| capability report | Fähigkeitsbericht | rapport de capacités | report schopností | informe de capacidades |
| compliance check | Compliance-Prüfung | vérification de conformité | kontrola souladu | verificación de cumplimiento |
| governance project | Governance-Projekt | projet de gouvernance | governance projekt | proyecto de gobernanza |
| information security manager | Informationssicherheitsbeauftragte(r) | responsable de la sécurité de l'information | manažer informační bezpečnosti | responsable de seguridad de la información |
| team leader | Teamleitung | responsable d'équipe | vedoucí týmu | responsable de equipo |
| assessor | Prüfer(in) / Assessor | évaluateur(trice) | posuzovatel | evaluador |
| assessment delegate / delegate | Assessment-Delegierte(r) | délégué(e) d'évaluation | zástupce posuzování / zástupce | delegado de la evaluación / delegado |
| qualified feedback | Qualifiziertes Feedback | retour qualifié | kvalifikovaná zpětná vazba | comentarios cualificados |
| campaign | Kampagne | campagne | kampaň | campaña |
| stereotype (assessment) | Stereotyp | stéréotype | stereotyp | estereotipo |
| template | Vorlage | modèle | šablona | plantilla |
| report | Bericht | rapport | report | informe |
| comment | Kommentar | commentaire | komentář | comentario |
| answering guide (AI) | Antwort-Leitfaden | guide de réponse | průvodce odpovídáním | guía de respuesta |
| direct link / direct view | direkter Link / Direktansicht | lien direct / vue directe | přímý odkaz / přímé zobrazení | enlace directo / vista directa |
| user | Benutzer | utilisateur | uživatel | usuario |
| role | Rolle | rôle | role | rol |
| administrator | Administrator | administrateur | správce | administrador |
| status: open / review / completed / closed | Offen / In Prüfung / Abgeschlossen / Geschlossen | Ouvert / En révision / Terminé / Clôturé | otevřeno / v kontrole / dokončeno / uzavřeno | abierta / en revisión / completada / cerrada |
| dashboard / home | Startseite | accueil | úvodní stránka | inicio |
| settings / configuration | Einstellungen / Konfiguration | paramètres / configuration | nastavení / konfigurace | ajustes / configuración |
| save / cancel / delete / edit / close | Speichern / Abbrechen / Löschen / Bearbeiten / Schließen | Enregistrer / Annuler / Supprimer / Modifier / Fermer | Uložit / Zrušit / Smazat / Upravit / Zavřít | Guardar / Cancelar / Eliminar / Editar / Cerrar |
| import / export | Import / Export | importer / exporter | import / export | importar / exportar |
| filter | Filter | filtre | filtr | filtro |
| search | Suche | recherche | hledání | búsqueda |
| expand all / collapse all | Alle aufklappen / zuklappen | Tout déployer / Tout réduire | Rozbalit vše / Sbalit vše | Expandir todo / Contraer todo |
| not applicable | nicht zutreffend | non applicable | nepoužije se | no aplicable |
