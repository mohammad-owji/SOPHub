package com.sophub.service;

import com.sophub.model.BetreuungsEinladung;
import com.sophub.model.Projekt;
import com.sophub.model.ProjektMitglied;
import com.sophub.model.User;
import com.sophub.repository.BetreuungsEinladungRepository;
import com.sophub.repository.DokumentRepository;
import com.sophub.repository.ProjektMitgliedRepository;
import com.sophub.repository.ProjektRepository;
import com.sophub.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;

@Service
public class ProjektService {

    private static final Logger log = LoggerFactory.getLogger(ProjektService.class);
    private static final String STATUS_ABGESCHLOSSEN = "abgeschlossen";
    private static final String STATUS_ENTWURF = "ENTWURF";
    private static final String STATUS_OFFEN = "OFFEN";
    private static final String STATUS_ANGENOMMEN = "ANGENOMMEN";
    private static final String STATUS_ABGELEHNT = "ABGELEHNT";

    // Auswahl im Ablehnungs-Dialog (Schluessel kommt vom Frontend, Text wird gespeichert und gemailt)
    public static final Map<String, String> ABLEHNUNGS_GRUENDE = new LinkedHashMap<>();
    static {
        ABLEHNUNGS_GRUENDE.put("KEINE_KAPAZITAET", "Keine freie Betreuungskapazität in diesem Semester");
        ABLEHNUNGS_GRUENDE.put("FACHGEBIET", "Das Thema passt nicht zu meinem Fachgebiet");
        ABLEHNUNGS_GRUENDE.put("SONSTIGES", "Sonstiger Grund");
    }
    private static final int MAX_LAENGE_KOMMENTAR = 1000;

    private final ProjektRepository projektRepository;
    private final ProjektMitgliedRepository projektMitgliedRepository;
    private final DokumentRepository dokumentRepository;
    private final UserRepository userRepository;
    private final EmailService emailService;
    private final AIService aiService;
    private final AnonymizerService anonymizerService;
    private final BetreuerService betreuerService;
    private final ProjektChatService projektChatService;
    private final BetreuungsEinladungRepository betreuungsEinladungRepository;

    public ProjektService(ProjektRepository projektRepository,
                          ProjektMitgliedRepository projektMitgliedRepository,
                          DokumentRepository dokumentRepository,
                          UserRepository userRepository,
                          EmailService emailService, AIService aiService,
                          AnonymizerService anonymizerService, BetreuerService betreuerService,
                          ProjektChatService projektChatService,
                          BetreuungsEinladungRepository betreuungsEinladungRepository) {
        this.projektRepository = projektRepository;
        this.projektMitgliedRepository = projektMitgliedRepository;
        this.dokumentRepository = dokumentRepository;
        this.userRepository = userRepository;
        this.emailService = emailService;
        this.aiService = aiService;
        this.anonymizerService = anonymizerService;
        this.betreuerService = betreuerService;
        this.projektChatService = projektChatService;
        this.betreuungsEinladungRepository = betreuungsEinladungRepository;
    }

    public List<Projekt> alleProjeKte() {
        return projektRepository.findAll();
    }

    public List<Projekt> nachRolle(String benutzername, String rolle) {
        if ("STUDENT".equals(rolle)) {
            User student = userRepository.findByBenutzername(benutzername)
                    .orElseThrow(() -> new RuntimeException("Benutzer nicht gefunden."));
            return projektRepository.findByStudentId(student.getId());
        }
        return projektRepository.findAll();
    }

    public Optional<Projekt> projektById(Long id) {
        return projektRepository.findById(id);
    }

    /**
     * "Meine Projekte": Projekte, bei denen die Person Ersteller:in ist, PLUS Projekte,
     * bei denen sie als Teammitglied hinzugefügt wurde. Ohne die Mitgliedschaften würden
     * eingeladene Teammitglieder ihr Projekt nicht sehen. Dubletten werden entfernt.
     */
    public List<Projekt> projektByStudent(Long studentId) {
        java.util.Map<Long, Projekt> nachId = new java.util.LinkedHashMap<>();
        for (Projekt p : projektRepository.findByStudentId(studentId)) {
            nachId.put(p.getId(), p);
        }
        for (ProjektMitglied m : projektMitgliedRepository.findByStudentId(studentId)) {
            Projekt p = m.getProjekt();
            if (p != null) {
                nachId.putIfAbsent(p.getId(), p);
            }
        }
        List<Projekt> ergebnis = new java.util.ArrayList<>(nachId.values());
        ergebnis.sort((a, b) -> Long.compare(b.getId(), a.getId()));
        return ergebnis;
    }

    /**
     * Alle Projekte, zu denen der eingeloggte Benutzer als Betreuer eingeladen wurde
     * (offene, angenommene und abgelehnte). Neueste zuerst.
     */
    public List<Projekt> einladungenFuer(String benutzername) {
        User betreuer = userRepository.findByBenutzername(benutzername)
                .orElseThrow(() -> new RuntimeException("Benutzer nicht gefunden."));

        List<Projekt> projekte = new java.util.ArrayList<>(projektRepository.findByBetreuerId(betreuer.getId()));
        projekte.sort((a, b) -> Long.compare(b.getId(), a.getId()));
        return projekte;
    }

    /**
     * Projekt erstellen mit einem Betreuer, der entweder aus der Liste gewaehlt (betreuerId)
     * oder vom Studenten selbst eingetippt wurde (Vorname, Name, E-Mail).
     * Ein eingetippter Betreuer wird ueber den BetreuerService gefunden oder neu angelegt.
     */
    public Projekt erstellen(Projekt projekt, Long studentId, Long betreuerId,
                             String neuerBetreuerVorname, String neuerBetreuerName,
                             String neuerBetreuerEmail) {
        pruefePflichtfelder(projekt);
        Long ausgewaehlteBetreuerId = betreuerId;

        boolean betreuerEingetippt = neuerBetreuerEmail != null && !neuerBetreuerEmail.isBlank();
        if (ausgewaehlteBetreuerId == null && betreuerEingetippt) {
            User betreuer = betreuerService.findeOderLegeAn(
                    neuerBetreuerVorname, neuerBetreuerName, neuerBetreuerEmail);
            ausgewaehlteBetreuerId = betreuer.getId();
        }

        return erstellen(projekt, studentId, ausgewaehlteBetreuerId);
    }

    public Projekt erstellen(Projekt projekt, Long studentId, Long betreuerId) {
        pruefePflichtfelder(projekt);

        User student = userRepository.findById(studentId)
                .orElseThrow(() -> new RuntimeException("Student nicht gefunden."));
        projekt.setStudent(student);

        User betreuer = null;
        if (betreuerId != null) {
            betreuer = userRepository.findById(betreuerId)
                    .orElseThrow(() -> new RuntimeException("Betreuer nicht gefunden."));
            projekt.setBetreuer(betreuer);
        }

        // Status beim Erstellen:
        // - Betreuer ausgewaehlt  -> OFFEN   (Anfrage wartet auf Antwort des Betreuers)
        // - kein Betreuer         -> ENTWURF
        if (projekt.getStatus() == null) {
            projekt.setStatus(betreuer != null ? STATUS_OFFEN : STATUS_ENTWURF);
        }

        Projekt gespeichert = projektRepository.save(projekt);

        // KI-Zusammenfassung wird nicht mehr synchron beim Anlegen erzeugt (blockierte die Anfrage),
        // sondern on-demand über GET /sop/api/projekte/{id}/ki-uebersicht.

        // Status-Zeile im Projekt-Chat: Projekt wurde erstellt (ggf. mit Betreuungsanfrage)
        projektChatService.ereignisProjektErstellt(gespeichert, student);
        if (betreuer != null) {
            projektChatService.ereignisAnfrageGesendet(gespeichert, student, betreuer);
        }

        // Eingeladener Betreuer bekommt eine Projektanfrage mit Link zur Einladungsseite
        if (betreuer != null) {
            emailService.sendeProjektAnfrageEmail(betreuer, student, gespeichert);
        }

        return gespeichert;
    }

    private void pruefePflichtfelder(Projekt projekt) {
        if (projekt == null
                || istLeer(projekt.getTitel())
                || istLeer(projekt.getFachbereich())
                || istLeer(projekt.getStudiengang())
                || istLeer(projekt.getProjektart())) {
            throw new IllegalArgumentException(
                    "Titel, Fachbereich, Studiengang und Projektart sind Pflichtfelder.");
        }

        projekt.setTitel(projekt.getTitel().trim());
        projekt.setFachbereich(projekt.getFachbereich().trim());
        projekt.setStudiengang(projekt.getStudiengang().trim());
        projekt.setProjektart(projekt.getProjektart().trim());
    }

    private boolean istLeer(String wert) {
        return wert == null || wert.isBlank();
    }

    public Projekt aktualisieren(Long id, Projekt aktuell) {
        return aktualisieren(id, aktuell, null, null);
    }

    public Projekt aktualisieren(Long id, Projekt aktuell, Long betreuerId) {
        return aktualisieren(id, aktuell, betreuerId, null);
    }

    public Projekt aktualisieren(Long id, Projekt aktuell, Long betreuerId, String benutzername) {
        Projekt vorhandenes = projektRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Projekt nicht gefunden."));

        String statusVorher = vorhandenes.getStatus();

        // Für die Status-Zeile im Chat festhalten, was sich ändert
        String titelVorher = vorhandenes.getTitel();
        String beschreibungVorher = vorhandenes.getBeschreibung();

        User neuerBetreuer = null;
        if (betreuerId != null) {
            boolean betreuerwechselNachAblehnung = STATUS_ABGELEHNT.equalsIgnoreCase(statusVorher);
            if (vorhandenes.getBetreuer() != null && !betreuerwechselNachAblehnung) {
                throw new IllegalArgumentException("Diesem Projekt ist bereits ein Betreuer zugewiesen.");
            }
            neuerBetreuer = userRepository.findById(betreuerId)
                    .orElseThrow(() -> new RuntimeException("Betreuer nicht gefunden."));
            if (neuerBetreuer.getRolle() == null
                    || !"PROFESSOR".equalsIgnoreCase(neuerBetreuer.getRolle().getName())) {
                throw new IllegalArgumentException("Der ausgewählte Benutzer ist kein Betreuer.");
            }
            if (betreuerwechselNachAblehnung && vorhandenes.getBetreuer() != null
                    && vorhandenes.getBetreuer().getId().equals(neuerBetreuer.getId())) {
                throw new IllegalArgumentException("Bitte wählen Sie einen anderen Betreuer aus.");
            }
            vorhandenes.setBetreuer(neuerBetreuer);
            vorhandenes.setStatus(STATUS_OFFEN);
        }

        // Aendern sich Titel oder Beschreibung, passt die alte KI-Zusammenfassung nicht mehr (von Dalia)
        boolean zusammenfassungVeraltet =
                (aktuell.getTitel() != null && !aktuell.getTitel().equals(vorhandenes.getTitel()))
                        || (aktuell.getBeschreibung() != null
                        && !aktuell.getBeschreibung().equals(vorhandenes.getBeschreibung()));

        if (aktuell.getTitel() != null) vorhandenes.setTitel(aktuell.getTitel());
        if (aktuell.getBeschreibung() != null) vorhandenes.setBeschreibung(aktuell.getBeschreibung());
        if (aktuell.getSemester() != null) vorhandenes.setSemester(aktuell.getSemester());
        if (aktuell.getFachbereich() != null) vorhandenes.setFachbereich(aktuell.getFachbereich());
        if (aktuell.getStudiengang() != null) vorhandenes.setStudiengang(aktuell.getStudiengang());
        if (aktuell.getProjektart() != null) vorhandenes.setProjektart(aktuell.getProjektart());
        if (aktuell.getSprache() != null) vorhandenes.setSprache(aktuell.getSprache());
        if (aktuell.getSchlagwoerter() != null) vorhandenes.setSchlagwoerter(aktuell.getSchlagwoerter());
        if (aktuell.getStatus() != null) vorhandenes.setStatus(aktuell.getStatus());
        if (aktuell.getZugriffsgrad() != null) vorhandenes.setZugriffsgrad(aktuell.getZugriffsgrad());
        if (aktuell.getGruppenanzahl() != null) vorhandenes.setGruppenanzahl(aktuell.getGruppenanzahl());
        if (aktuell.getRate() != null) vorhandenes.setRate(aktuell.getRate());
        if (aktuell.getKiGeneriert() != null) vorhandenes.setKiGeneriert(aktuell.getKiGeneriert());
        if (zusammenfassungVeraltet) {
            vorhandenes.setKiZusammenfassung(null);
            vorhandenes.setKiGeneriert(false);
        }

        boolean titelGeaendert = aktuell.getTitel() != null && !aktuell.getTitel().equals(titelVorher);
        boolean beschreibungGeaendert = aktuell.getBeschreibung() != null
                && !aktuell.getBeschreibung().equals(beschreibungVorher);

        Projekt gespeichert = projektRepository.save(vorhandenes);

        // Status-Zeile im Projekt-Chat: Wer hat was bearbeitet?
        User handelnder = benutzername == null ? null
                : userRepository.findByBenutzername(benutzername).orElse(null);
        if (handelnder == null) {
            handelnder = gespeichert.getStudent();
        }
        if (titelGeaendert || beschreibungGeaendert) {
            String was;
            if (titelGeaendert && beschreibungGeaendert) {
                was = "Titel und Beschreibung";
            } else if (titelGeaendert) {
                was = "Titel";
            } else {
                was = "Beschreibung";
            }
            projektChatService.ereignisProjektBearbeitet(gespeichert, handelnder, was);
        }
        if (neuerBetreuer != null) {
            projektChatService.ereignisAnfrageGesendet(gespeichert, handelnder, neuerBetreuer);
        }

        if (neuerBetreuer != null && gespeichert.getStudent() != null) {
            emailService.sendeProjektAnfrageEmailSofort(neuerBetreuer, gespeichert.getStudent(), gespeichert);
        }

        boolean wurdeArchiviert = STATUS_ABGESCHLOSSEN.equalsIgnoreCase(gespeichert.getStatus())
                && !STATUS_ABGESCHLOSSEN.equalsIgnoreCase(statusVorher);
        if (wurdeArchiviert) {
            zusammenfassungGenerierenFallsNoetig(gespeichert);
        }

        return gespeichert;
    }

    public void einladungErneutSenden(Long id) {
        Projekt projekt = projektRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Projekt nicht gefunden."));
        if (projekt.getBetreuer() == null) {
            throw new IllegalStateException("Dem Projekt ist kein Betreuer zugewiesen.");
        }
        if (!STATUS_OFFEN.equals(projekt.getStatus())) {
            throw new IllegalStateException("Die Einladung ist nicht mehr offen.");
        }
        if (projekt.getStudent() == null) {
            throw new IllegalStateException("Dem Projekt ist kein Ersteller zugewiesen.");
        }

        emailService.sendeProjektAnfrageEmailSofort(projekt.getBetreuer(), projekt.getStudent(), projekt);
    }

    // Projekt annehmen
    // Nur moeglich, wenn das Projekt OFFEN ist.
    // Wurde ein Betreuer eingeladen, darf nur genau dieser Betreuer annehmen.
    public Projekt annehmen(Long projektId, Long betreuerId) {
        Projekt projekt = projektRepository.findById(projektId)
                .orElseThrow(() -> new RuntimeException("Projekt nicht gefunden."));

        User betreuer = userRepository.findById(betreuerId)
                .orElseThrow(() -> new RuntimeException("Betreuer nicht gefunden."));

        pruefeAnfrageOffen(projekt, betreuerId);

        projekt.setBetreuer(betreuer);
        projekt.setStatus(STATUS_ANGENOMMEN);
        // Eine fruehere Ablehnung gilt nicht mehr
        projekt.setAblehnungsGrund(null);
        projekt.setAblehnungsKommentar(null);
        projekt.setAbgelehntAm(null);

        Projekt gespeichert = projektRepository.save(projekt);

        // Status-Zeile im Projekt-Chat: Anfrage angenommen
        projektChatService.ereignisAnfrageAngenommen(gespeichert, betreuer);

        // Student informieren: Projektanfrage wurde angenommen
        if (gespeichert.getStudent() != null) {
            emailService.sendeProjektEntscheidungEmail(gespeichert.getStudent(), betreuer, gespeichert, true);
        }

        return gespeichert;
    }

    // Projekt ablehnen
    // Nur moeglich, wenn das Projekt OFFEN ist.
    // Wurde ein Betreuer eingeladen, darf nur genau dieser Betreuer ablehnen.
    // Der Betreuer muss einen Grund auswaehlen; bei "Sonstiges" ist eine Erklaerung Pflicht.
    // Der Betreuer bleibt im Projekt gespeichert, damit nachvollziehbar ist, wer abgelehnt hat.
    public Projekt ablehnen(Long projektId, Long betreuerId, String grundSchluessel, String kommentar) {
        Projekt projekt = projektRepository.findById(projektId)
                .orElseThrow(() -> new RuntimeException("Projekt nicht gefunden."));

        User betreuer = userRepository.findById(betreuerId)
                .orElseThrow(() -> new RuntimeException("Betreuer nicht gefunden."));

        pruefeAnfrageOffen(projekt, betreuerId);

        String grund = grundSchluessel == null ? null : ABLEHNUNGS_GRUENDE.get(grundSchluessel.trim().toUpperCase());
        if (grund == null) {
            throw new IllegalArgumentException("Bitte wählen Sie einen Grund für die Ablehnung aus.");
        }
        String erklaerung = kommentar == null ? "" : kommentar.trim();
        if ("SONSTIGES".equalsIgnoreCase(grundSchluessel.trim()) && erklaerung.isEmpty()) {
            throw new IllegalArgumentException("Bitte beschreiben Sie den Grund für die Ablehnung.");
        }
        if (erklaerung.length() > MAX_LAENGE_KOMMENTAR) {
            throw new IllegalArgumentException("Die Erklärung darf höchstens " + MAX_LAENGE_KOMMENTAR + " Zeichen lang sein.");
        }

        projekt.setStatus(STATUS_ABGELEHNT);
        projekt.setAblehnungsGrund(grund);
        projekt.setAblehnungsKommentar(erklaerung.isEmpty() ? null : erklaerung);
        projekt.setAbgelehntAm(LocalDateTime.now());

        Projekt gespeichert = projektRepository.save(projekt);

        // Status-Zeile im Projekt-Chat: Anfrage abgelehnt (mit Grund)
        projektChatService.ereignisAnfrageAbgelehnt(gespeichert, betreuer, grund);

        // Ganzes Team informieren (Ersteller:in und Teammitglieder), mit Grund
        if (gespeichert.getStudent() != null) {
            emailService.sendeProjektAblehnungEmail(gespeichert.getStudent(), betreuer, gespeichert);
        }
        for (ProjektMitglied mitglied : projektMitgliedRepository.findByProjektId(projektId)) {
            User person = mitglied.getStudent();
            if (person != null && (gespeichert.getStudent() == null
                    || !person.getId().equals(gespeichert.getStudent().getId()))) {
                emailService.sendeProjektAblehnungEmail(person, betreuer, gespeichert);
            }
        }

        return gespeichert;
    }

    /** Stimmt der angemeldete Benutzer mit dem Betreuer aus der Adresse ueberein? */
    public boolean istAngemeldeterBenutzer(Long benutzerId, String benutzername) {
        return userRepository.findById(benutzerId)
                .map(u -> u.getBenutzername() != null && u.getBenutzername().equals(benutzername))
                .orElse(false);
    }

    // Gemeinsame Pruefung fuer annehmen() und ablehnen()
    private void pruefeAnfrageOffen(Projekt projekt, Long betreuerId) {
        if (!STATUS_OFFEN.equals(projekt.getStatus())) {
            throw new RuntimeException("Das Projekt wurde bereits bearbeitet.");
        }

        User eingeladenerBetreuer = projekt.getBetreuer();
        if (eingeladenerBetreuer != null && !eingeladenerBetreuer.getId().equals(betreuerId)) {
            throw new RuntimeException("Sie sind nicht der eingeladene Betreuer dieses Projekts.");
        }
    }

    /**
     * Projekt loeschen (von Dalia). Vorher werden Teammitglieder und Tags entfernt und die
     * Dokumente vom Projekt getrennt, damit keine Fremdschluessel-Fehler entstehen.
     * Mitteilungen und Abgaben loescht die Datenbank automatisch mit (ON DELETE CASCADE).
     * <ul>
     *     <li>Aktive Betreuung (Projekt ANGENOMMEN oder ABGESCHLOSSEN): nur Betreuer:in oder Co-Betreuung.</li>
     *     <li>Sonst (ENTWURF, OFFEN, ABGELEHNT): das Team selbst. Eine Professorin, die nur angefragt ist
     *     oder abgelehnt hat, betreut das Projekt (noch) nicht.</li>
     * </ul>
     */
    @Transactional
    public void loeschen(Long id, String benutzername) {
        Projekt projekt = projektRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Projekt nicht gefunden."));

        User benutzer = userRepository.findByBenutzername(benutzername)
                .orElseThrow(() -> new NoSuchElementException("Benutzer nicht gefunden."));
        if (betreuungAktiv(projekt)) {
            // Betreuer:in oder angenommene Co-Betreuung (gleiche Rechte)
            if (!istBetreuung(projekt, benutzer)) {
                throw new AccessDeniedException("Nur die Betreuung (Betreuer:in oder Co-Betreuung) kann das Projekt löschen.");
            }
        } else if (!istTeammitglied(projekt, benutzer)) {
            throw new AccessDeniedException("Solange keine aktive Betreuung besteht, können nur Projekt-Ersteller und Teammitglieder das Projekt löschen.");
        }

        projektMitgliedRepository.deleteByProjektId(id);
        dokumentRepository.trenneVonProjekt(id);
        projekt.getTags().clear();
        projektRepository.saveAndFlush(projekt);
        projektRepository.delete(projekt);
    }

    public void loeschanfrageSenden(Long id, String benutzername) {
        Projekt projekt = projektRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Projekt nicht gefunden."));
        if (!betreuungAktiv(projekt)) {
            throw new IllegalStateException("Das Projekt hat keine aktive Betreuung. Das Team kann es selbst löschen.");
        }

        User anfragender = userRepository.findByBenutzername(benutzername)
                .orElseThrow(() -> new NoSuchElementException("Benutzer nicht gefunden."));
        if (!istTeammitglied(projekt, anfragender)) {
            throw new AccessDeniedException("Nur Projekt-Ersteller und Teammitglieder können eine Löschanfrage senden.");
        }

        // Die Anfrage geht an die Betreuer:in und an alle angenommenen Co-Betreuungen
        emailService.sendeProjektLoeschanfrageEmail(projekt.getBetreuer(), anfragender, projekt);
        for (BetreuungsEinladung co : betreuungsEinladungRepository.findByProjektIdAndArtAndStatus(
                projekt.getId(), BetreuungsEinladung.ART_CO_BETREUUNG, BetreuungsEinladung.ANGENOMMEN)) {
            if (co.getEingeladener() != null) {
                emailService.sendeProjektLoeschanfrageEmail(co.getEingeladener(), anfragender, projekt);
            }
        }
    }

    /**
     * Gehoert die Person zur Betreuung des Projekts (Betreuer:in oder angenommene Co-Betreuung)?
     * Wird z.B. vom ProjektController genutzt, damit die Co-Betreuung dieselbe Projektansicht bekommt.
     */
    public boolean istBetreuung(Long projektId, String benutzername) {
        Projekt projekt = projektRepository.findById(projektId).orElse(null);
        User benutzer = userRepository.findByBenutzername(benutzername).orElse(null);
        return projekt != null && benutzer != null && istBetreuung(projekt, benutzer);
    }

    // Die Betreuung ist erst nach der Annahme aktiv (dieselbe Regel wie bei Mitteilungen, Abgaben und Chat)
    private boolean betreuungAktiv(Projekt projekt) {
        String status = projekt.getStatus() == null ? "" : projekt.getStatus();
        return projekt.getBetreuer() != null
                && (STATUS_ANGENOMMEN.equalsIgnoreCase(status) || STATUS_ABGESCHLOSSEN.equalsIgnoreCase(status));
    }

    private boolean istBetreuung(Projekt projekt, User benutzer) {
        if (projekt.getBetreuer() != null && projekt.getBetreuer().getId().equals(benutzer.getId())) {
            return true;
        }
        return betreuungsEinladungRepository.istCoBetreuer(projekt.getId(), benutzer.getId());
    }

    private boolean istTeammitglied(Projekt projekt, User benutzer) {
        return (projekt.getStudent() != null && projekt.getStudent().getId().equals(benutzer.getId()))
                || projektMitgliedRepository.existsByProjektIdAndStudentId(projekt.getId(), benutzer.getId());
    }

    /**
     * Erzeugt (bei Bedarf) eine KI-Zusammenfassung für ein Projekt und gibt sie zurück.
     * Existiert bereits eine Zusammenfassung, wird sie unverändert zurückgegeben (kein erneuter KI-Aufruf).
     * Der Text wird vor dem KI-Aufruf immer über den AnonymizerService anonymisiert.
     */
    public String zusammenfassungErzeugen(Long projektId) {
        Projekt projekt = projektRepository.findById(projektId)
                .orElseThrow(() -> new RuntimeException("Projekt nicht gefunden."));

        if (projekt.getKiZusammenfassung() != null && !projekt.getKiZusammenfassung().isBlank()) {
            return projekt.getKiZusammenfassung();
        }

        String prompt = PromptTemplates.projektZusammenfassung(
                projekt.getTitel(), projekt.getBeschreibung(), projekt.getSchlagwoerter());
        String anonymisiert = anonymizerService.anonymisiere(prompt, projekt.getId());
        String zusammenfassung = aiService.generiereAntwort(anonymisiert);

        projekt.setKiZusammenfassung(zusammenfassung);
        projektRepository.save(projekt);

        return zusammenfassung;
    }

    private void zusammenfassungGenerierenFallsNoetig(Projekt projekt) {
        try {
            zusammenfassungErzeugen(projekt.getId());
        } catch (Exception e) {
            log.warn("KI-Zusammenfassung konnte für Projekt {} nicht automatisch erzeugt werden: {}",
                    projekt.getId(), e.getMessage());
        }
    }
}