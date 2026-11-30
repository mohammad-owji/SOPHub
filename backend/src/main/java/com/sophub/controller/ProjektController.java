package com.sophub.controller;

import com.sophub.model.AIResponse;
import com.sophub.model.Projekt;
import com.sophub.model.Tag;
import com.sophub.model.User;
import com.sophub.service.EmailService;
import com.sophub.service.ProjektKiService;
import com.sophub.service.ProjektService;
import com.sophub.service.MitgliedschaftService;
import com.sophub.repository.BetreuungsEinladungRepository;
import com.sophub.repository.UserRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.NoSuchElementException;

@RestController
@RequestMapping("/sop/api/projekte")
public class ProjektController {

    private final ProjektService projektService;
    private final ProjektKiService projektKiService;
    private final MitgliedschaftService mitgliedschaftService;
    private final BetreuungsEinladungRepository betreuungsEinladungRepository;
    private final UserRepository userRepository;

    public ProjektController(ProjektService projektService, ProjektKiService projektKiService,
                             MitgliedschaftService mitgliedschaftService,
                             BetreuungsEinladungRepository betreuungsEinladungRepository,
                             UserRepository userRepository) {
        this.projektService = projektService;
        this.projektKiService = projektKiService;
        this.mitgliedschaftService = mitgliedschaftService;
        this.betreuungsEinladungRepository = betreuungsEinladungRepository;
        this.userRepository = userRepository;
    }

    @GetMapping
    public ResponseEntity<List<Projekt>> alleProjeKte(Authentication authentication) {
        String benutzername = authentication.getName();
        String rolle = authentication.getAuthorities().stream()
                .findFirst()
                .map(a -> a.getAuthority() != null ? a.getAuthority().replace("ROLE_", "") : "STUDENT")
                .orElse("STUDENT");
        return ResponseEntity.ok(projektService.nachRolle(benutzername, rolle));
    }

    @GetMapping("/alle")
    public ResponseEntity<List<Projekt>> alle(Authentication authentication) {
        List<Projekt> liste = projektService.alleProjeKte();
        if (authentication != null) {
            Long userId = userRepository.findByBenutzername(authentication.getName()).map(User::getId).orElse(null);
            for (Projekt projekt : liste) {
                boolean zugriff = mitgliedschaftService.istErsteller(projekt.getId(), authentication.getName())
                        || mitgliedschaftService.istTeammitglied(projekt.getId(), authentication.getName())
                        || (projekt.getBetreuer() != null
                            && authentication.getName().equals(projekt.getBetreuer().getBenutzername()))
                        || betreuungsEinladungRepository.istCoBetreuer(projekt.getId(), userId);
                projekt.setZugangsberechtigt(zugriff);
            }
        }
        return ResponseEntity.ok(liste);
    }

    @GetMapping("/{id}")
        public ResponseEntity<?> projektById(@PathVariable Long id, Authentication authentication) {
        Projekt projekt = projektService.projektById(id).orElse(null);
        if (projekt == null) return ResponseEntity.notFound().build();

        boolean owner = mitgliedschaftService.istErsteller(id, authentication.getName());
        boolean teammitglied = mitgliedschaftService.istTeammitglied(id, authentication.getName());
        // Betreuer:in oder Co-Betreuung (gleiche Rechte)
        boolean betreuung = projektService.istBetreuung(id, authentication.getName());
        if (owner || teammitglied || betreuung) return ResponseEntity.ok(projekt);
        return ResponseEntity.ok(oeffentlicheAnsicht(projekt));
        }

        @GetMapping("/{id}/details")
        public ResponseEntity<?> projektDetails(@PathVariable Long id, Authentication authentication) {
        Projekt projekt = projektService.projektById(id).orElse(null);
        if (projekt == null) return ResponseEntity.notFound().build();

        boolean owner = mitgliedschaftService.istErsteller(id, authentication.getName());
        boolean teammitglied = mitgliedschaftService.istTeammitglied(id, authentication.getName());
        // Betreuer:in oder angenommene Co-Betreuung: beide bekommen die volle Projektansicht
        boolean betreuer = projektService.istBetreuung(id, authentication.getName());
        if (!owner && !teammitglied && !betreuer) {
            return ResponseEntity.ok(oeffentlicheAnsicht(projekt));
        }

        return ResponseEntity.ok(new ProjektDetailansicht(
            projekt.getId(), projekt.getTitel(), projekt.getBeschreibung(), projekt.getSemester(),
            projekt.getFachbereich(), projekt.getStudiengang(), projekt.getProjektart(), projekt.getStatus(),
            projekt.getGruppenanzahl(), projekt.getSchlagwoerter(),
            projekt.getStudent() == null ? null : new PersonAnsicht(projekt.getStudent()),
            projekt.getBetreuer() == null ? null : new PersonAnsicht(projekt.getBetreuer()),
            projekt.getTags().stream().map(TagAnsicht::new).toList(), owner, teammitglied, betreuer,
            projekt.getAblehnungsGrund(), projekt.getAblehnungsKommentar(), projekt.getAbgelehntAm()));
    }

    // Einladungen des eingeloggten Betreuers.
    // Wer eingeloggt ist, steht im JWT-Token -> niemand kann fremde Einladungen abrufen.
    @GetMapping("/einladungen")
    public ResponseEntity<?> meineEinladungen(Authentication authentication) {
        try {
            return ResponseEntity.ok(projektService.einladungenFuer(authentication.getName()));
        } catch (Exception e) {
            return ResponseEntity.status(400).body(e.getMessage());
        }
    }

    @GetMapping("/student/{studentId}")
    public ResponseEntity<List<Projekt>> projektByStudent(@PathVariable Long studentId) {
        return ResponseEntity.ok(projektService.projektByStudent(studentId));
    }

    // Betreuer entweder per betreuerId (aus der Liste gewaehlt)
    // oder per betreuerVorname + betreuerName + betreuerEmail (selbst eingetippt)
    @PostMapping("/student/{studentId}")
    public ResponseEntity<?> erstellen(@PathVariable Long studentId,
                                        @RequestParam(required = false) Long betreuerId,
                                        @RequestParam(required = false) String betreuerVorname,
                                        @RequestParam(required = false) String betreuerName,
                                        @RequestParam(required = false) String betreuerEmail,
                                        @RequestBody Projekt projekt) {
        try {
            return ResponseEntity.ok(projektService.erstellen(
                    projekt, studentId, betreuerId, betreuerVorname, betreuerName, betreuerEmail));
        } catch (Exception e) {
            return ResponseEntity.status(400).body(e.getMessage());
        }
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> aktualisieren(@PathVariable Long id, @RequestBody Projekt projekt,
                                           @RequestParam(required = false) Long betreuerId,
                                           Authentication authentication) {
        if (!mitgliedschaftService.darfProjektVerwalten(id, authentication.getName())) {
            return ResponseEntity.status(403).body("Nur Projekt-Ersteller und Teammitglieder können das Projekt bearbeiten.");
        }
        try {
            // Titel darf nicht leer sein (null = "nicht aendern" ist erlaubt)
            String titel = getrimmt(projekt.getTitel());
            if (titel != null && titel.isEmpty()) {
                return ResponseEntity.status(400).body("Der Projekttitel darf nicht leer sein.");
            }

            // Gruppengroesse: 1 bis 10 und nicht kleiner als das aktuelle Team
            Integer gruppenanzahl = projekt.getGruppenanzahl();
            if (gruppenanzahl != null) {
                if (gruppenanzahl < 1 || gruppenanzahl > 10) {
                    return ResponseEntity.status(400).body("Die Gruppengröße muss zwischen 1 und 10 liegen.");
                }
                int aktuelleTeamgroesse = 1 + mitgliedschaftService.mitglieder(id).size();
                if (gruppenanzahl < aktuelleTeamgroesse) {
                    return ResponseEntity.status(400).body("Die Gruppengröße kann nicht kleiner sein als das aktuelle Team ("
                            + aktuelleTeamgroesse + " Personen). Bitte zuerst Teammitglieder entfernen.");
                }
            }

            // Betreuerzuweisung und Wechsel nach einer Ablehnung werden im Service geprueft.
            Projekt aenderung = new Projekt();
            aenderung.setTitel(titel);
            aenderung.setBeschreibung(projekt.getBeschreibung());
            aenderung.setSemester(getrimmt(projekt.getSemester()));
            aenderung.setFachbereich(getrimmt(projekt.getFachbereich()));
            aenderung.setStudiengang(getrimmt(projekt.getStudiengang()));
            aenderung.setProjektart(getrimmt(projekt.getProjektart()));
            aenderung.setGruppenanzahl(gruppenanzahl);
            return ResponseEntity.ok(projektService.aktualisieren(id, aenderung, betreuerId, authentication.getName()));
        } catch (EmailService.EmailVersandException e) {
            return ResponseEntity.status(502).body(e.getMessage());
        } catch (Exception e) {
            return ResponseEntity.status(400).body(e.getMessage());
        }
    }

    @PostMapping("/{id}/einladung/erneut-senden")
    public ResponseEntity<?> einladungErneutSenden(@PathVariable Long id, Authentication authentication) {
        if (!mitgliedschaftService.istErsteller(id, authentication.getName())) {
            return ResponseEntity.status(403).body("Nur der Projekt-Ersteller kann die Einladung erneut senden.");
        }
        try {
            projektService.einladungErneutSenden(id);
            return ResponseEntity.noContent().build();
        } catch (EmailService.EmailVersandException e) {
            return ResponseEntity.status(502).body(e.getMessage());
        } catch (IllegalStateException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        } catch (NoSuchElementException e) {
            return ResponseEntity.notFound().build();
        }
    }

    // Projekt annehmen (nur der angemeldete, eingeladene Betreuer selbst)
    @PutMapping("/{projektId}/annehmen/{betreuerId}")
    public ResponseEntity<?> annehmen(@PathVariable Long projektId, @PathVariable Long betreuerId,
                                      Authentication authentication) {
        if (!projektService.istAngemeldeterBenutzer(betreuerId, authentication.getName())) {
            return ResponseEntity.status(403).body("Sie können nur für sich selbst entscheiden.");
        }
        try {
            return ResponseEntity.ok(projektService.annehmen(projektId, betreuerId));
        } catch (Exception e) {
            return ResponseEntity.status(400).body(e.getMessage());
        }
    }

    // Projekt ablehnen: Grund (Pflicht) und Erklaerung (Pflicht bei "Sonstiges") im Body
    @PutMapping("/{projektId}/ablehnen/{betreuerId}")
    public ResponseEntity<?> ablehnen(@PathVariable Long projektId, @PathVariable Long betreuerId,
                                      @RequestBody(required = false) AblehnungAnfrage anfrage,
                                      Authentication authentication) {
        if (!projektService.istAngemeldeterBenutzer(betreuerId, authentication.getName())) {
            return ResponseEntity.status(403).body("Sie können nur für sich selbst entscheiden.");
        }
        try {
            String grund = anfrage == null ? null : anfrage.grund();
            String kommentar = anfrage == null ? null : anfrage.kommentar();
            return ResponseEntity.ok(projektService.ablehnen(projektId, betreuerId, grund, kommentar));
        } catch (Exception e) {
            return ResponseEntity.status(400).body(e.getMessage());
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> loeschen(@PathVariable Long id, Authentication authentication) {
        try {
            projektService.loeschen(id, authentication.getName());
            return ResponseEntity.ok("Projekt gelöscht.");
        } catch (AccessDeniedException e) {
            return ResponseEntity.status(403).body(e.getMessage());
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(404).body(e.getMessage());
        }
    }

    @PostMapping("/{id}/loeschanfrage")
    public ResponseEntity<?> loeschanfrageSenden(@PathVariable Long id, Authentication authentication) {
        try {
            projektService.loeschanfrageSenden(id, authentication.getName());
            return ResponseEntity.noContent().build();
        } catch (AccessDeniedException e) {
            return ResponseEntity.status(403).body(e.getMessage());
        } catch (IllegalStateException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(404).body(e.getMessage());
        }
    }

    @PostMapping("/{id}/zusammenfassung")
    public ResponseEntity<?> zusammenfassungErzeugen(@PathVariable Long id) {
        try {
            String zusammenfassung = projektService.zusammenfassungErzeugen(id);
            return ResponseEntity.ok(new AIResponse(zusammenfassung));
        } catch (Exception e) {
            return ResponseEntity.status(503).body(e.getMessage());
        }
    }
    /**
     * KI-Übersicht des Projekts: skriptbasierte Projektzusammenfassung und
     * kategorisierte Stichwörter aus allen Dokumenten des Projekts.
     * Wird beim ersten Aufruf erzeugt und gecacht; {@code ?neu=true} erzwingt
     * eine Neuerzeugung.
     */
    @GetMapping("/{id}/ki-uebersicht")
    public ResponseEntity<?> kiUebersicht(@PathVariable Long id,
                                          @RequestParam(value = "neu", defaultValue = "false") boolean neu) {
        try {
            return ResponseEntity.ok(projektKiService.uebersicht(id, neu));
        } catch (Exception e) {
            return ResponseEntity.status(503).body(e.getMessage());
        }
    }

    record OeffentlicheProjektansicht(Long id, String titel, String beschreibung,
                                      boolean istOwner, boolean istTeammitglied) {}

    record ProjektDetailansicht(Long id, String titel, String beschreibung, String semester,
                                String fachbereich, String studiengang, String projektart, String status, Integer gruppenanzahl,
                                String schlagwoerter, PersonAnsicht student, PersonAnsicht betreuer,
                                List<TagAnsicht> tags, boolean istOwner, boolean istTeammitglied, boolean istBetreuer,
                                String ablehnungsGrund, String ablehnungsKommentar, java.time.LocalDateTime abgelehntAm) {}

    /** Body von PUT /{projektId}/ablehnen/{betreuerId} */
    record AblehnungAnfrage(String grund, String kommentar) {}

    record PersonAnsicht(Long id, String vorname, String name, String benutzername) {
        PersonAnsicht(User user) {
            this(user.getId(), user.getVorname(), user.getName(), user.getBenutzername());
        }
    }

    record TagAnsicht(Long id, String name) {
        TagAnsicht(Tag tag) {
            this(tag.getId(), tag.getName());
        }
    }

    // Leerzeichen am Anfang/Ende entfernen; null bleibt null ("Feld nicht aendern")
    private String getrimmt(String text) {
        return text == null ? null : text.trim();
    }

    private OeffentlicheProjektansicht oeffentlicheAnsicht(Projekt projekt) {
        return new OeffentlicheProjektansicht(projekt.getId(), projekt.getTitel(), projekt.getBeschreibung(), false, false);
    }
}