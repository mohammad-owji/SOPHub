package com.sophub.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sophub.model.EmailTemplate;
import com.sophub.model.Projekt;
import com.sophub.model.User;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.time.format.DateTimeFormatter;
import java.util.Map;

@Service
public class EmailService {

    private static final Logger log = LoggerFactory.getLogger(EmailService.class);
    private static final String REGISTRIERUNGS_TEMPLATE = "email-templates/registrierung.json";
    private static final String BESTAETIGUNGS_TEMPLATE = "email-templates/email-bestaetigung.json";
    private static final String BETREUER_ZUWEISUNGS_TEMPLATE = "email-templates/betreuer-zuweisung.json";
    private static final String TEAM_HINZUGEFUEGT_TEMPLATE = "email-templates/team-hinzugefuegt.json";
    private static final String PROJEKT_ANFRAGE_TEMPLATE = "email-templates/projekt-anfrage.json";
    private static final String PROJEKT_ANFRAGE_BESTAETIGUNG_TEMPLATE =
            "email-templates/projekt-anfrage-bestaetigung.json";
    private static final String PROJEKT_ANGENOMMEN_TEMPLATE = "email-templates/projekt-angenommen.json";
    private static final String PROJEKT_ABGELEHNT_TEMPLATE = "email-templates/projekt-abgelehnt.json";
    private static final String CO_BETREUUNG_EINLADUNG_TEMPLATE = "email-templates/co-betreuung-einladung.json";
    private static final String CO_BETREUUNG_ANTWORT_TEMPLATE = "email-templates/co-betreuung-antwort.json";
    private static final String UEBERGABE_ANFRAGE_TEMPLATE = "email-templates/uebergabe-anfrage.json";
    private static final String UEBERGABE_ANTWORT_TEMPLATE = "email-templates/uebergabe-antwort.json";
    private static final String UEBERGABE_TEAM_TEMPLATE = "email-templates/uebergabe-team.json";
    private static final String PROJEKT_LOESCHANFRAGE_TEMPLATE = "email-templates/projekt-loeschanfrage.json";
    private static final DateTimeFormatter DATUM_FORMAT = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private final JavaMailSender mailSender;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${app.mail.from}")
    private String absenderAdresse;

    // Adresse des React-Frontends. Daraus wird der Link in der Projektanfrage-Mail gebaut.
    // Steht nichts in application.properties, wird http://localhost:5173 verwendet.
    @Value("${app.frontend.url:http://localhost:5173}")
    private String frontendUrl;

    // Test-Umleitung: Ist diese Adresse gesetzt, gehen ALLE Mails an sie statt an den echten Empfaenger.
    // So bekommen echte Personen (z.B. Betreuer) beim Entwickeln keine Testmails.
    // Leer lassen (oder Zeile weglassen), damit Mails an die echten Empfaenger gehen.
    @Value("${app.mail.test-empfaenger:}")
    private String testEmpfaenger;

    public EmailService(JavaMailSender mailSender) {
        this.mailSender = mailSender;
    }

    @Async
    public void sendeRegistrierungsEmail(User user) {
        Map<String, String> werte = Map.of(
                "benutzername", user.getBenutzername(),
                "email", user.getEmail(),
                "name", user.getName(),
                "vorname", user.getVorname()
        );
        sende(REGISTRIERUNGS_TEMPLATE, user.getEmail(), werte);
    }

    /**
     * Schickt nach der Registrierung den Link zur Bestaetigung der E-Mail-Adresse.
     * Der Link fuehrt auf die React-Route /email-bestaetigen?token=...
     * Der Token wird als Parameter uebergeben (nicht aus dem User gelesen),
     * weil diese Methode im Hintergrund (@Async) laeuft.
     */
    @Async
    public void sendeBestaetigungsEmail(User user, String token) {
        String link = frontendUrl + "/email-bestaetigen?token=" + token;

        Map<String, String> werte = Map.of(
                "vorname", textOderStrich(user.getVorname()),
                "name", textOderStrich(user.getName()),
                "benutzername", textOderStrich(user.getBenutzername()),
                "link", link
        );
        sende(BESTAETIGUNGS_TEMPLATE, user.getEmail(), werte);
    }

    @Async
    public void sendeBetreuerZuweisungsEmail(User betreuer, User student, Projekt projekt) {
        Map<String, String> werte = Map.of(
                "betreuerVorname", betreuer.getVorname(),
                "betreuerName", betreuer.getName(),
                "studentVorname", student.getVorname(),
                "studentName", student.getName(),
                "projektTitel", projekt.getTitel(),
                "datum", projekt.getErstelltAm() != null
                        ? projekt.getErstelltAm().format(DATUM_FORMAT)
                        : java.time.LocalDate.now().format(DATUM_FORMAT)
        );
        sende(BETREUER_ZUWEISUNGS_TEMPLATE, betreuer.getEmail(), werte);
    }

    @Async
    public void sendeTeamMitgliedEmail(User mitglied, User ersteller, Projekt projekt) {
        Map<String, String> werte = Map.of(
                "mitgliedVorname", mitglied.getVorname(),
                "mitgliedName", mitglied.getName(),
                "erstellerVorname", ersteller.getVorname(),
                "erstellerName", ersteller.getName(),
                "projektTitel", projekt.getTitel(),
                "datum", java.time.LocalDate.now().format(DATUM_FORMAT)
        );
        sende(TEAM_HINZUGEFUEGT_TEMPLATE, mitglied.getEmail(), werte);
    }

    /**
     * Schickt dem eingeladenen Betreuer eine Projektanfrage mit Link zur Einladungsseite.
     * Der Link fuehrt direkt auf die React-Route /project-invitation/{projektId}.
     */
    @Async
    public void sendeProjektAnfrageEmail(User betreuer, User student, Projekt projekt) {
        sendeProjektAnfrageEmailIntern(betreuer, student, projekt, false);
    }

    public void sendeProjektAnfrageEmailSofort(User betreuer, User student, Projekt projekt) {
        sendeProjektAnfrageEmailIntern(betreuer, student, projekt, true);
        sendeProjektAnfrageBestaetigungEmail(betreuer, student, projekt);
    }

    private void sendeProjektAnfrageEmailIntern(User betreuer, User student, Projekt projekt, boolean fehlerMelden) {
        String link = frontendUrl + "/project-invitation/" + projekt.getId();

        Map<String, String> werte = Map.of(
                "betreuerVorname", textOderStrich(betreuer.getVorname()),
                "betreuerName", textOderStrich(betreuer.getName()),
                "studentVorname", textOderStrich(student.getVorname()),
                "studentName", textOderStrich(student.getName()),
                "projektTitel", textOderStrich(projekt.getTitel()),
                "fachbereich", textOderStrich(projekt.getFachbereich()),
                "projektart", textOderStrich(projekt.getProjektart()),
                "semester", textOderStrich(projekt.getSemester()),
                "link", link
        );
        sende(PROJEKT_ANFRAGE_TEMPLATE, betreuer.getEmail(), werte,
                fehlerMelden ? "Die Betreuer-Einladung konnte nicht per E-Mail versendet werden. Bitte versuchen Sie es erneut."
                        : null);
    }

    private void sendeProjektAnfrageBestaetigungEmail(User betreuer, User student, Projekt projekt) {
        String link = frontendUrl + "/projectdetails/" + projekt.getId();
        Map<String, String> werte = Map.of(
                "studentVorname", textOderStrich(student.getVorname()),
                "betreuerVorname", textOderStrich(betreuer.getVorname()),
                "betreuerName", textOderStrich(betreuer.getName()),
                "projektTitel", textOderStrich(projekt.getTitel()),
                "link", link
        );
        sende(PROJEKT_ANFRAGE_BESTAETIGUNG_TEMPLATE, student.getEmail(), werte);
    }

    public static class EmailVersandException extends RuntimeException {
        public EmailVersandException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * Informiert den Studenten, ob der eingeladene Betreuer das Projekt angenommen oder abgelehnt hat.
     * Der Link fuehrt auf die Projektdetails: /projectdetails/{projektId}.
     */
    @Async
    public void sendeProjektEntscheidungEmail(User student, User betreuer, Projekt projekt, boolean angenommen) {
        String link = frontendUrl + "/projectdetails/" + projekt.getId();
        String vorlage = angenommen ? PROJEKT_ANGENOMMEN_TEMPLATE : PROJEKT_ABGELEHNT_TEMPLATE;

        Map<String, String> werte = Map.of(
                "studentVorname", textOderStrich(student.getVorname()),
                "studentName", textOderStrich(student.getName()),
                "betreuerVorname", textOderStrich(betreuer.getVorname()),
                "betreuerName", textOderStrich(betreuer.getName()),
                "projektTitel", textOderStrich(projekt.getTitel()),
                "fachbereich", textOderStrich(projekt.getFachbereich()),
                "projektart", textOderStrich(projekt.getProjektart()),
                "semester", textOderStrich(projekt.getSemester()),
                "link", link
        );
        sende(vorlage, student.getEmail(), werte);
    }

    /**
     * Informiert eine Person aus dem Team, dass die Betreuung die Projektanfrage abgelehnt hat,
     * mit dem ausgewaehlten Grund und der optionalen Erklaerung.
     */
    @Async
    public void sendeProjektAblehnungEmail(User empfaenger, User betreuer, Projekt projekt) {
        String link = frontendUrl + "/projectdetails/" + projekt.getId();
        String erklaerung = projekt.getAblehnungsKommentar() == null || projekt.getAblehnungsKommentar().isBlank()
                ? ""
                : "\nErklärung: " + projekt.getAblehnungsKommentar();

        Map<String, String> werte = Map.of(
                "studentVorname", textOderStrich(empfaenger.getVorname()),
                "studentName", textOderStrich(empfaenger.getName()),
                "betreuerVorname", textOderStrich(betreuer.getVorname()),
                "betreuerName", textOderStrich(betreuer.getName()),
                "projektTitel", textOderStrich(projekt.getTitel()),
                "projektart", textOderStrich(projekt.getProjektart()),
                "semester", textOderStrich(projekt.getSemester()),
                "grund", textOderStrich(projekt.getAblehnungsGrund()),
                "erklaerung", erklaerung,
                "link", link
        );
        sende(PROJEKT_ABGELEHNT_TEMPLATE, empfaenger.getEmail(), werte);
    }

    /**
     * Einladung zur Co-Betreuung an eine Hochschul-E-Mail. Hat die Person noch kein Konto,
     * steht in der Mail, dass sie sich mit genau dieser Adresse registrieren soll.
     */
    @Async
    public void sendeCoBetreuungEinladungEmail(String email, User konto, User einladender, Projekt projekt,
                                               String nachricht) {
        String anrede = konto == null ? "" : (textOderLeer(konto.getVorname()) + " " + textOderLeer(konto.getName())).trim();
        String kontoHinweis = konto != null
                ? "Bitte melden Sie sich in SOPHub an und nehmen Sie die Einladung unter \"Einladungen\" an oder lehnen Sie sie ab."
                : "Sie haben noch kein SOPHub-Konto. Bitte registrieren Sie sich mit genau dieser E-Mail-Adresse ("
                + email + "). Danach finden Sie die Einladung unter \"Einladungen\".";

        Map<String, String> werte = Map.of(
                "anrede", anrede.isEmpty() ? "liebe Kollegin, lieber Kollege" : anrede,
                "einladenderVorname", textOderStrich(einladender.getVorname()),
                "einladenderName", textOderStrich(einladender.getName()),
                "projektTitel", textOderStrich(projekt.getTitel()),
                "projektart", textOderStrich(projekt.getProjektart()),
                "semester", textOderStrich(projekt.getSemester()),
                "nachricht", nachricht == null || nachricht.isBlank() ? "" : "\nNachricht: " + nachricht + "\n",
                "kontoHinweis", kontoHinweis,
                "link", frontendUrl + "/einladungen"
        );
        sende(CO_BETREUUNG_EINLADUNG_TEMPLATE, email, werte);
    }

    /** Meldet der einladenden Person, ob die Co-Betreuung angenommen oder abgelehnt wurde. */
    @Async
    public void sendeCoBetreuungAntwortEmail(User empfaenger, User person, Projekt projekt, boolean angenommen) {
        Map<String, String> werte = Map.of(
                "empfaengerVorname", textOderStrich(empfaenger.getVorname()),
                "empfaengerName", textOderStrich(empfaenger.getName()),
                "personVorname", textOderStrich(person.getVorname()),
                "personName", textOderStrich(person.getName()),
                "projektTitel", textOderStrich(projekt.getTitel()),
                "entscheidung", angenommen ? "angenommen" : "abgelehnt",
                "link", frontendUrl + "/projectdetails/" + projekt.getId()
        );
        sende(CO_BETREUUNG_ANTWORT_TEMPLATE, empfaenger.getEmail(), werte);
    }

    /** Bittet eine Person, die Betreuung eines Projekts zu uebernehmen (Uebergabe). */
    @Async
    public void sendeUebergabeAnfrageEmail(String email, User konto, User betreuer, Projekt projekt, String grund) {
        String anrede = konto == null ? "" : (textOderLeer(konto.getVorname()) + " " + textOderLeer(konto.getName())).trim();
        String kontoHinweis = konto != null
                ? "Bitte melden Sie sich in SOPHub an und nehmen Sie die Übergabe unter \"Einladungen\" an oder lehnen Sie sie ab."
                : "Sie haben noch kein SOPHub-Konto. Bitte registrieren Sie sich mit genau dieser E-Mail-Adresse ("
                + email + "). Danach finden Sie die Anfrage unter \"Einladungen\".";

        Map<String, String> werte = Map.of(
                "anrede", anrede.isEmpty() ? "liebe Kollegin, lieber Kollege" : anrede,
                "betreuerVorname", textOderStrich(betreuer.getVorname()),
                "betreuerName", textOderStrich(betreuer.getName()),
                "projektTitel", textOderStrich(projekt.getTitel()),
                "projektart", textOderStrich(projekt.getProjektart()),
                "semester", textOderStrich(projekt.getSemester()),
                "grund", grund == null || grund.isBlank() ? "" : "\nGrund: " + grund + "\n",
                "kontoHinweis", kontoHinweis,
                "link", frontendUrl + "/einladungen"
        );
        sende(UEBERGABE_ANFRAGE_TEMPLATE, email, werte);
    }

    /** Meldet der bisherigen Betreuer:in, ob die Uebergabe angenommen oder abgelehnt wurde. */
    @Async
    public void sendeUebergabeAntwortEmail(User empfaenger, User person, Projekt projekt, boolean angenommen) {
        Map<String, String> werte = Map.of(
                "empfaengerVorname", textOderStrich(empfaenger.getVorname()),
                "empfaengerName", textOderStrich(empfaenger.getName()),
                "personVorname", textOderStrich(person.getVorname()),
                "personName", textOderStrich(person.getName()),
                "projektTitel", textOderStrich(projekt.getTitel()),
                "entscheidung", angenommen ? "angenommen" : "abgelehnt",
                "folge", angenommen
                        ? "Die Betreuung liegt ab sofort bei " + textOderStrich(person.getVorname()) + " "
                            + textOderStrich(person.getName()) + "."
                        : "Sie betreuen das Projekt weiterhin. Sie können es an eine andere Person übergeben.",
                "link", frontendUrl + "/projectdetails/" + projekt.getId()
        );
        sende(UEBERGABE_ANTWORT_TEMPLATE, empfaenger.getEmail(), werte);
    }

    /** Informiert eine Person aus dem Team ueber den Wechsel der Betreuung. */
    @Async
    public void sendeUebergabeTeamEmail(User empfaenger, User bisher, User neu, Projekt projekt) {
        Map<String, String> werte = Map.of(
                "empfaengerVorname", textOderStrich(empfaenger.getVorname()),
                "empfaengerName", textOderStrich(empfaenger.getName()),
                "bisherVorname", textOderStrich(bisher.getVorname()),
                "bisherName", textOderStrich(bisher.getName()),
                "neuVorname", textOderStrich(neu.getVorname()),
                "neuName", textOderStrich(neu.getName()),
                "projektTitel", textOderStrich(projekt.getTitel()),
                "link", frontendUrl + "/projectdetails/" + projekt.getId()
        );
        sende(UEBERGABE_TEAM_TEMPLATE, empfaenger.getEmail(), werte);
    }

    private String textOderLeer(String text) {
        return text == null ? "" : text.trim();
    }

    @Async
    public void sendeProjektLoeschanfrageEmail(User betreuer, User anfragender, Projekt projekt) {
        String link = frontendUrl + "/projectdetails/" + projekt.getId();
        Map<String, String> werte = Map.of(
                "betreuerVorname", textOderStrich(betreuer.getVorname()),
                "betreuerName", textOderStrich(betreuer.getName()),
                "anfragenderVorname", textOderStrich(anfragender.getVorname()),
                "anfragenderName", textOderStrich(anfragender.getName()),
                "projektTitel", textOderStrich(projekt.getTitel()),
                "link", link
        );
        sende(PROJEKT_LOESCHANFRAGE_TEMPLATE, betreuer.getEmail(), werte);
    }

    // Map.of(...) erlaubt keine null-Werte. Leere Felder werden deshalb als "-" angezeigt.
    private String textOderStrich(String text) {
        return (text == null || text.isBlank()) ? "-" : text;
    }

    private void sende(String templatePfad, String empfaenger, Map<String, String> werte) {
        sende(templatePfad, empfaenger, werte, null);
    }

    private void sende(String templatePfad, String empfaenger, Map<String, String> werte, String fehlermeldung) {
        try {
            if (empfaenger == null || empfaenger.isBlank()) {
                throw new IllegalArgumentException("Die Empfängeradresse ist leer.");
            }

            EmailTemplate template = ladeTemplate(templatePfad);

            String betreff = fuelleTemplate(template.getSubject(), werte);
            String text = fuelleTemplate(template.getBody(), werte);
            String tatsaechlicherEmpfaenger = empfaenger;

            // Test-Umleitung aktiv? Dann an die Testadresse schicken und den echten Empfaenger im Text vermerken.
            if (testEmpfaenger != null && !testEmpfaenger.isBlank()) {
                tatsaechlicherEmpfaenger = testEmpfaenger;
                betreff = "[TEST] " + betreff;
                text = "[TEST] Eigentlich an: " + empfaenger + "\n\n" + text;
            }

            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(absenderAdresse);
            message.setTo(tatsaechlicherEmpfaenger);
            message.setSubject(betreff);
            message.setText(text);

            long start = System.currentTimeMillis();
            mailSender.send(message);
            log.info("E-Mail ({}) gesendet an {} (eigentlicher Empfaenger: {}) in {} ms [Thread: {}]",
                    templatePfad, tatsaechlicherEmpfaenger, empfaenger, System.currentTimeMillis() - start,
                    Thread.currentThread().getName());
        } catch (Exception e) {
            log.error("E-Mail ({}) konnte nicht an {} gesendet werden.", templatePfad, empfaenger, e);
            if (fehlermeldung != null) {
                throw new EmailVersandException(fehlermeldung, e);
            }
        }
    }

    private EmailTemplate ladeTemplate(String klassenpfad) throws IOException {
        try (InputStream in = new ClassPathResource(klassenpfad).getInputStream()) {
            return objectMapper.readValue(in, EmailTemplate.class);
        }
    }

    private String fuelleTemplate(String vorlage, Map<String, String> werte) {
        String ergebnis = vorlage;
        for (Map.Entry<String, String> eintrag : werte.entrySet()) {
            ergebnis = ergebnis.replace("${" + eintrag.getKey() + "}", eintrag.getValue());
        }
        return ergebnis;
    }
}