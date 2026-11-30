package com.sophub.model;

import jakarta.persistence.*;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.time.LocalDateTime;

/**
 * Eine Nachricht im internen Projekt-Chat.
 * <p>
 * Der Chat ist bewusst an das PROJEKT gebunden (nicht an einzelne Teilnehmer):
 * Wer Zugriff auf das Projekt hat (Team + Betreuung), sieht den gesamten Verlauf.
 * Dadurch sieht auch ein später hinzugefügtes Teammitglied automatisch alle
 * bisherigen Nachrichten.
 */
@Entity
@Table(name = "projekt_chat_nachrichten")
public class ProjektChatNachricht {

    /**
     * NACHRICHT = normale Chat-Nachricht (wird links/rechts als Blase angezeigt).
     * EREIGNIS  = automatische Status-Zeile (Projekt erstellt, Datei hochgeladen, Anfrage
     *             angenommen ...). Wird im Chat mittig als Zeitleisten-Eintrag angezeigt
     *             (wie der Verlauf bei GitHub) und kann nicht gelöscht werden.
     */
    public enum Typ { NACHRICHT, EREIGNIS }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // Wird das Projekt geloescht, verschwindet auch sein Chat
    @ManyToOne(optional = false)
    @JoinColumn(name = "projekt_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Projekt projekt;

    @ManyToOne(optional = false)
    @JoinColumn(name = "autor_id", nullable = false)
    private User autor;

    @Column(columnDefinition = "TEXT", nullable = false)
    private String text;

    // Normale Nachricht oder automatische Ereignis-/Status-Zeile
    @Enumerated(EnumType.STRING)
    @Column(name = "typ", nullable = false, length = 20, columnDefinition = "varchar(20) default 'NACHRICHT'")
    private Typ typ = Typ.NACHRICHT;

    // Soft-Delete: Die Nachricht bleibt im Verlauf stehen, der Inhalt wird aber entfernt
    // und im Frontend als "Nachricht gelöscht" angezeigt (wie bei WhatsApp).
    @Column(name = "geloescht", nullable = false, columnDefinition = "boolean default false")
    private boolean geloescht = false;

    @Column(name = "erstellt_am", nullable = false, updatable = false)
    private LocalDateTime erstelltAm;

    @PrePersist
    protected void onCreate() {
        erstelltAm = LocalDateTime.now();
        if (typ == null) {
            typ = Typ.NACHRICHT;
        }
    }

    public Long getId() { return id; }
    public Projekt getProjekt() { return projekt; }
    public User getAutor() { return autor; }
    public String getText() { return text; }
    public Typ getTyp() { return typ == null ? Typ.NACHRICHT : typ; }
    public boolean isEreignis() { return getTyp() == Typ.EREIGNIS; }
    public boolean isGeloescht() { return geloescht; }
    public LocalDateTime getErstelltAm() { return erstelltAm; }

    public void setId(Long id) { this.id = id; }
    public void setProjekt(Projekt projekt) { this.projekt = projekt; }
    public void setAutor(User autor) { this.autor = autor; }
    public void setText(String text) { this.text = text; }
    public void setTyp(Typ typ) { this.typ = typ; }
    public void setGeloescht(boolean geloescht) { this.geloescht = geloescht; }
    public void setErstelltAm(LocalDateTime erstelltAm) { this.erstelltAm = erstelltAm; }
}
