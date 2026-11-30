package com.sophub.service;

import com.sophub.model.Projekt;
import com.sophub.model.ProjektMitglied;
import com.sophub.model.User;
import com.sophub.repository.BetreuungsEinladungRepository;
import com.sophub.repository.ProjektMitgliedRepository;
import com.sophub.repository.ProjektRepository;
import com.sophub.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class MitgliedschaftService {

    private final ProjektMitgliedRepository projektMitgliedRepository;
    private final ProjektRepository projektRepository;
    private final UserRepository userRepository;
    private final EmailService emailService;
    private final BetreuungsEinladungRepository betreuungsEinladungRepository;
    private final ProjektChatService projektChatService;

    public MitgliedschaftService(ProjektMitgliedRepository projektMitgliedRepository,
                                 ProjektRepository projektRepository,
                                 UserRepository userRepository,
                                 EmailService emailService,
                                 BetreuungsEinladungRepository betreuungsEinladungRepository,
                                 ProjektChatService projektChatService) {
        this.projektMitgliedRepository = projektMitgliedRepository;
        this.projektRepository = projektRepository;
        this.userRepository = userRepository;
        this.emailService = emailService;
        this.betreuungsEinladungRepository = betreuungsEinladungRepository;
        this.projektChatService = projektChatService;
    }

    /** Ist die Person angenommene Co-Betreuung des Projekts (gleiche Rechte wie die Betreuung)? */
    public boolean istCoBetreuer(Long projektId, Long userId) {
        return betreuungsEinladungRepository.istCoBetreuer(projektId, userId);
    }

    public List<ProjektMitglied> mitglieder(Long projektId) {
        return projektMitgliedRepository.findByProjektId(projektId);
    }

    public boolean istErsteller(Long projektId, String benutzername) {
        Projekt projekt = projektRepository.findById(projektId)
                .orElseThrow(() -> new RuntimeException("Projekt nicht gefunden."));
        User benutzer = userRepository.findByBenutzername(benutzername)
                .orElseThrow(() -> new RuntimeException("Benutzer nicht gefunden."));
        return projekt.getStudent() != null && projekt.getStudent().getId().equals(benutzer.getId());
    }

    public boolean istTeammitglied(Long projektId, String benutzername) {
        User benutzer = userRepository.findByBenutzername(benutzername)
                .orElseThrow(() -> new RuntimeException("Benutzer nicht gefunden."));
        return projektMitgliedRepository.existsByProjektIdAndStudentId(projektId, benutzer.getId());
    }

    public boolean darfProjektVerwalten(Long projektId, String benutzername) {
        return istErsteller(projektId, benutzername) || istTeammitglied(projektId, benutzername);
    }

    /**
     * Darf der Nutzer interne Details/Inhalte des Projekts sehen?
     * Das sind Admins, der zugewiesene Betreuer, die Co-Betreuung, der Ersteller und Teammitglieder -
     * dieselbe Regel wie beim Zugriff auf Original-Dokumente (F27).
     */
    public boolean darfInterneDetails(Long projektId, String benutzername) {
        User benutzer = userRepository.findByBenutzername(benutzername)
                .orElseThrow(() -> new RuntimeException("Benutzer nicht gefunden."));
        if (benutzer.getRolle() != null && "ADMIN".equalsIgnoreCase(benutzer.getRolle().getName())) {
            return true;
        }
        Projekt projekt = projektRepository.findById(projektId)
                .orElseThrow(() -> new RuntimeException("Projekt nicht gefunden."));
        if (projekt.getBetreuer() != null && projekt.getBetreuer().getId().equals(benutzer.getId())) {
            return true;
        }
        if (projekt.getStudent() != null && projekt.getStudent().getId().equals(benutzer.getId())) {
            return true;
        }
        if (projektMitgliedRepository.existsByProjektIdAndStudentId(projektId, benutzer.getId())) {
            return true;
        }
        return betreuungsEinladungRepository.istCoBetreuer(projektId, benutzer.getId());
    }

    public ProjektMitglied hinzufuegen(Long projektId, Long studentId) {
        Projekt projekt = projektRepository.findById(projektId)
                .orElseThrow(() -> new RuntimeException("Projekt nicht gefunden."));
        User student = userRepository.findById(studentId)
                .orElseThrow(() -> new RuntimeException("Student nicht gefunden."));

        if (!"STUDENT".equals(student.getRolle().getName())) {
            throw new RuntimeException("Nur Studierende können als Teammitglied hinzugefügt werden.");
        }
        if (projekt.getStudent() != null && projekt.getStudent().getId().equals(studentId)) {
            throw new RuntimeException("Diese Person ist bereits der Projekt-Ersteller.");
        }
        if (projektMitgliedRepository.existsByProjektIdAndStudentId(projektId, studentId)) {
            throw new RuntimeException("Diese Person ist bereits Teammitglied.");
        }
        if (projekt.getGruppenanzahl() != null) {
            int aktuelleGroesse = 1 + projektMitgliedRepository.findByProjektId(projektId).size();
            if (aktuelleGroesse >= projekt.getGruppenanzahl()) {
                throw new RuntimeException("Maximale Gruppengröße (" + projekt.getGruppenanzahl() + ") bereits erreicht.");
            }
        }

        ProjektMitglied mitglied = new ProjektMitglied();
        mitglied.setProjekt(projekt);
        mitglied.setStudent(student);
        ProjektMitglied gespeichert = projektMitgliedRepository.save(mitglied);

        // Status-Zeile im Projekt-Chat: Teammitglied hinzugefügt
        // (hinzufügen darf nur der Ersteller -> als handelnde Person eintragen)
        projektChatService.ereignisMitgliedHinzugefuegt(projekt, projekt.getStudent(), student);

        if (projekt.getStudent() != null) {
            emailService.sendeTeamMitgliedEmail(student, projekt.getStudent(), projekt);
        }

        return gespeichert;
    }

    // @Transactional ist noetig: "deleteBy..." laedt den Eintrag zuerst und loescht ihn dann.
    // Beides muss in EINER Transaktion passieren, sonst bricht Spring mit einem Fehler ab.
    @Transactional
    public void entfernen(Long projektId, Long studentId) {
        projektMitgliedRepository.deleteByProjektIdAndStudentId(projektId, studentId);
    }
}