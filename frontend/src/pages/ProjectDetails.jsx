import { useEffect, useState } from "react";
import { Link, useNavigate, useParams, useSearchParams } from "react-router-dom";
import Navbar from "../components/Navbar";
import AuswahlFeld from "../components/AuswahlFeld";
import DokumentAnsicht from "../components/DokumentAnsicht";
import ProjektMitteilungen from "../components/ProjektMitteilungen";
import ProjektChat from "../components/ProjektChat";
import ProjektAnforderungen from "../components/ProjektAnforderungen";
import ProjektStatusBadge from "../components/ProjektStatus";
import ProjektBetreuung from "../components/ProjektBetreuung";
import {
    getAuth,
    getProjektDetails,
    aktualisiereProjekt,
    sendeProjektEinladungErneut,
    loescheProjekt,
    sendeProjektLoeschanfrage,
    getDokumenteFuerProjekt,
    downloadDokument,
    uploadDokument,
    loescheDokument,
    getStudenten,
    getProfessoren,
    getProjektMitglieder,
    mitgliedHinzufuegen,
    mitgliedEntfernen,
} from "../services/api";
import { getKiUebersicht } from "../services/aiService";
import {
    SEMESTER,
    FACHBEREICHE,
    GRUPPENGROESSEN,
    studiengaengeFuer,
    projektartenFuer,
    nachFachbereichWechsel,
    nachStudiengangWechsel,
} from "../components/ProjektOptionen";
import "./ProjectDetails.css";

// Systemkonto der Beispielprojekte (siehe BeispielprojekteInitializer im Backend)
const BEISPIEL_KONTO = "sophub.beispielprojekte";

// Anfangsbuchstaben fuer die runden Namens-Symbole, z.B. "Max Mustermann" -> "MM"
const initialen = (vorname, name) =>
    `${(vorname || "").charAt(0)}${(name || "").charAt(0)}`.toUpperCase() || "?";

// Auswahl im Upload-Dialog: kanonische Dokumenttypen (muessen zum Backend-Enum passen).
const DOKUMENT_TYP_OPTIONEN = {
    LASTENHEFT: "Lastenheft",
    PFLICHTENHEFT: "Pflichtenheft",
    ABSCHLUSSBERICHT: "Abschlussbericht",
    PRAESENTATION: "Präsentation",
    SONSTIGES: "Sonstiges",
};

// Anzeige-Labels: kanonische Typen plus alte Freitext-Werte (fuer Bestandsdaten).
const DOKUMENT_TYP_LABEL = {
    ...DOKUMENT_TYP_OPTIONEN,
    DATENBANKMODELL: "Datenbankmodell",
    DOKUMENTATION: "Dokumentation",
    TESTKONZEPT: "Testkonzept",
};

const KATEGORIE_LABEL = {
    themenbereich: "Themenbereich",
    fachliche_kernfunktionen: "Fachliche Kernfunktionen",
    technologien: "Technologien",
    architektur_muster: "Architektur & Muster",
    vorgehensmodell: "Vorgehensmodell",
    verfuegbare_dokumente: "Verfügbare Dokumente",
    zielgruppen_rollen: "Zielgruppen & Rollen",
    nichtfunktionale_schwerpunkte: "Nichtfunktionale Schwerpunkte",
    externe_systeme_integrationen: "Externe Systeme",
    erforderliche_kompetenzen: "Erforderliche Kompetenzen",
    projektstatus_reifegrad: "Projektstatus",
};

const TECH_LABEL = {
    sprachen: "Sprachen",
    frontend: "Frontend",
    backend: "Backend",
    datenbank: "Datenbank",
    schnittstellen_apis: "Schnittstellen & APIs",
    sicherheit_auth: "Sicherheit & Auth",
    testwerkzeuge: "Testwerkzeuge",
    devops_infrastruktur: "DevOps & Infrastruktur",
    modellierung_diagramme: "Modellierung & Diagramme",
    dokumentation_werkzeuge: "Dokumentation",
    ki_ml: "KI / ML",
    sonstige: "Sonstige",
};

// Formularwerte aus einem Projekt bilden (fuer "Bearbeiten" und "Abbrechen")
const formularAusProjekt = (p) => ({
    titel: p?.titel || "",
    beschreibung: p?.beschreibung || "",
    semester: p?.semester || "",
    fachbereich: p?.fachbereich || "",
    studiengang: p?.studiengang || "",
    projektart: p?.projektart || "",
    gruppenanzahl: p?.gruppenanzahl != null ? String(p.gruppenanzahl) : "",
});

function StichwortBadges({ items }) {
    if (!Array.isArray(items) || items.length === 0) return null;
    return (
        <div className="d-flex flex-wrap gap-2">
            {items.map((item, index) => (
                <span className="badge bg-primary" key={`${item.wert || item}-${index}`}>
                    {typeof item === "string" ? item : item.wert}
                </span>
            ))}
        </div>
    );
}

function ProjectDetails() {
    const { id } = useParams();
    const [searchParams] = useSearchParams();
    const navigate = useNavigate();

    const auth = getAuth();

    const [projekt, setProjekt] = useState(null);
    const [dokumente, setDokumente] = useState([]);
    const [fehler, setFehler] = useState("");
    const [mitglieder, setMitglieder] = useState([]);
    const [alleStudenten, setAlleStudenten] = useState([]);
    const [professoren, setProfessoren] = useState([]);
    const [betreuerAuswahl, setBetreuerAuswahl] = useState("");
    const [betreuerLadeFehler, setBetreuerLadeFehler] = useState("");
    const [einladungLaedt, setEinladungLaedt] = useState(false);
    const [einladungMeldung, setEinladungMeldung] = useState("");
    const [einladungFehler, setEinladungFehler] = useState("");
    const [suche, setSuche] = useState("");
    const [mitgliedFehler, setMitgliedFehler] = useState("");
    const [kiLaedt, setKiLaedt] = useState(false);
    const [kiFehler, setKiFehler] = useState("");
    const [kiUebersicht, setKiUebersicht] = useState(null);
    const [bearbeitung, setBearbeitung] = useState(false);
    const [speichertProjekt, setSpeichertProjekt] = useState(false);
    const [projektForm, setProjektForm] = useState(formularAusProjekt(null));
    const [projektFehler, setProjektFehler] = useState("");
    const [datei, setDatei] = useState(null);
    const [dateiTyp, setDateiTyp] = useState("SONSTIGES");
    const [dokumentFehler, setDokumentFehler] = useState("");
    const [dokumentLaedt, setDokumentLaedt] = useState(false);
    const [ansichtDokument, setAnsichtDokument] = useState(null);
    const [wirdGeloescht, setWirdGeloescht] = useState(false);
    const [loeschFehler, setLoeschFehler] = useState("");
    const [loeschanfrageLaedt, setLoeschanfrageLaedt] = useState(false);
    const [loeschanfrageFehler, setLoeschanfrageFehler] = useState("");
    const [loeschanfrageGesendet, setLoeschanfrageGesendet] = useState(false);

    // Reiter: "uebersicht", "kommunikation" (Mitteilungen + Chat) oder "abgaben".
    // ?reiter=abgaben, ?reiter=mitteilungen oder ?reiter=chat oeffnet direkt den passenden Reiter
    // (z.B. aus einer E-Mail). Die alten Adressen funktionieren also weiter.
    const reiterAusAdresse = searchParams.get("reiter");
    const [reiter, setReiter] = useState(
        reiterAusAdresse === "abgaben"
            ? "abgaben"
            : ["mitteilungen", "chat", "kommunikation"].includes(reiterAusAdresse) ? "kommunikation" : "uebersicht"
    );
    // Umschalter im Reiter "Kommunikation": "mitteilungen" oder "chat"
    const [kommunikationAnsicht, setKommunikationAnsicht] = useState(
        reiterAusAdresse === "chat" ? "chat" : "mitteilungen"
    );
    const [mitteilungZugriff, setMitteilungZugriff] = useState(false);
    const [mitteilungAnzahl, setMitteilungAnzahl] = useState(0);
    const [chatZugriff, setChatZugriff] = useState(false);
    const [chatUngelesen, setChatUngelesen] = useState(0);
    const [anforderungZugriff, setAnforderungZugriff] = useState(false);
    const [offeneAbgaben, setOffeneAbgaben] = useState(0);

    const ladeMitglieder = () => {
        getProjektMitglieder(id)
            .then((data) => setMitglieder(data || []))
            .catch(() => setMitglieder([]));
    };

    // Nach einer Einreichung im Reiter "Abgaben" steht die Datei auch in der Dokumentenliste
    const ladeDokumente = () => {
        getDokumenteFuerProjekt(id)
            .then((liste) => setDokumente(liste || []))
            .catch(() => { });
    };

    useEffect(() => {
        if (!id) return;

        setFehler("");
        setProjekt(null);
        getProjektDetails(id)
            .then((daten) => {
                setProjekt(daten);
                setProjektForm(formularAusProjekt(daten));

                if (daten.istOwner || daten.istTeammitglied) {
                    getDokumenteFuerProjekt(id)
                        .then((liste) => setDokumente(liste || []))
                        .catch(() => setDokumente([]));
                    ladeMitglieder();
                } else {
                    setDokumente([]);
                    setMitglieder([]);
                }

                if (daten.istOwner) {
                    getStudenten()
                        .then((liste) => setAlleStudenten(liste || []))
                        .catch(() => setAlleStudenten([]));
                } else {
                    setAlleStudenten([]);
                }

                if ((daten.istOwner || daten.istTeammitglied)
                    && (!daten.betreuer || daten.status === "ABGELEHNT")) {
                    getProfessoren()
                        .then((liste) => {
                            setProfessoren(liste || []);
                            setBetreuerLadeFehler("");
                        })
                        .catch(() => setBetreuerLadeFehler("Betreuerliste konnte nicht geladen werden."));
                } else {
                    setProfessoren([]);
                }
            })
            .catch(() => setFehler("Projekt konnte nicht geladen werden."));
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [id]);

    useEffect(() => {
        if (!id) return;

        let aktiv = true;
        setKiUebersicht(null);
        setKiLaedt(true);
        setKiFehler("");

        getKiUebersicht(id)
            .then((daten) => {
                if (aktiv) setKiUebersicht(daten);
            })
            .catch((error) => {
                if (aktiv) setKiFehler(error.message || "Zusammenfassung konnte nicht geladen werden.");
            })
            .finally(() => {
                if (aktiv) setKiLaedt(false);
            });

        return () => {
            aktiv = false;
        };
    }, [id]);

    const istErsteller = Boolean(projekt?.istOwner);
    const istTeammitglied = Boolean(projekt?.istTeammitglied);
    const darfBearbeiten = istErsteller || istTeammitglied;
    const istBetreuer = Boolean(projekt?.istBetreuer);
    const betreuerZugewiesen = Boolean(projekt?.betreuer);
    const betreuerKannGeaendertWerden = projekt?.status === "ABGELEHNT";
    const betreuerAnzeigen = betreuerZugewiesen && !betreuerKannGeaendertWerden;
    // Die Betreuung ist erst nach der Annahme aktiv. Vorher (offen, abgelehnt) loescht das Team selbst.
    const betreuungAktiv = betreuerZugewiesen
        && ["ANGENOMMEN", "ABGESCHLOSSEN"].includes((projekt?.status || "").toUpperCase());
    const darfProjektLoeschen = betreuungAktiv ? istBetreuer : darfBearbeiten;
    const darfLoeschanfrageSenden = betreuungAktiv && darfBearbeiten;
    const aktuelleGroesse = 1 + mitglieder.length;
    const maxErreicht = projekt?.gruppenanzahl != null && aktuelleGroesse >= projekt.gruppenanzahl;

    const gefilterteStudenten = suche.trim()
        ? alleStudenten.filter((s) => {
            const vollerName = `${s.vorname} ${s.name}`.toLowerCase();
            return (
                vollerName.includes(suche.toLowerCase()) &&
                s.id !== projekt?.student?.id &&
                !mitglieder.some((m) => m.studentId === s.id)
            );
        })
        : [];

    const handleHinzufuegen = async (studentId) => {
        setMitgliedFehler("");
        try {
            await mitgliedHinzufuegen(id, studentId);
            setSuche("");
            ladeMitglieder();
        } catch (error) {
            setMitgliedFehler(error.message || "Teammitglied konnte nicht hinzugefügt werden.");
        }
    };

    const handleEntfernen = async (studentId) => {
        try {
            await mitgliedEntfernen(id, studentId);
            ladeMitglieder();
        } catch {
            setMitgliedFehler("Teammitglied konnte nicht entfernt werden.");
        }
    };

    const speichereProjekt = async (event) => {
        event.preventDefault();
        setProjektFehler("");
        setSpeichertProjekt(true);
        if (!projektForm.titel.trim()) {
            setProjektFehler("Bitte einen Projekttitel angeben.");
            setSpeichertProjekt(false);
            return;
        }
        try {
            const aktualisiert = await aktualisiereProjekt(id, {
                ...projektForm,
                gruppenanzahl: projektForm.gruppenanzahl ? Number(projektForm.gruppenanzahl) : null,
            }, betreuerAuswahl || null);
            setProjekt((vorher) => ({ ...vorher, ...aktualisiert }));
            if (betreuerAuswahl) {
                setEinladungFehler("");
                setEinladungMeldung("Die Anfrage wurde an den Betreuer gesendet. Du erhältst eine Bestätigung per E-Mail.");
            }
            setBetreuerAuswahl("");
            setBearbeitung(false);
            if (dokumente.length > 0) {
                setKiLaedt(true);
                try {
                    setKiUebersicht(await getKiUebersicht(id, true));
                } catch (error) {
                    setKiFehler(error.message || "KI-Übersicht konnte nicht aktualisiert werden.");
                } finally {
                    setKiLaedt(false);
                }
            }
        } catch (error) {
            setProjektFehler(error.message || "Projekt konnte nicht gespeichert werden.");
            if (betreuerAuswahl) {
                try {
                    const aktuellesProjekt = await getProjektDetails(id);
                    setProjekt(aktuellesProjekt);
                    setProjektForm(formularAusProjekt(aktuellesProjekt));
                    if (aktuellesProjekt.betreuer) {
                        setEinladungFehler(error.message || "Die Betreuer-Einladung konnte nicht versendet werden.");
                        setBearbeitung(false);
                        setBetreuerAuswahl("");
                    }
                } catch (ladeFehler) {
                    setProjektFehler(
                        `${error.message || "Projekt konnte nicht gespeichert werden."} `
                        + `Der Projektstatus konnte nicht neu geladen werden: ${ladeFehler.message}`
                    );
                }
            }
        } finally {
            setSpeichertProjekt(false);
        }
    };

    const einladungErneutSenden = async () => {
        setEinladungLaedt(true);
        setEinladungFehler("");
        setEinladungMeldung("");
        try {
            await sendeProjektEinladungErneut(id);
            setEinladungMeldung("Die Einladung wurde erneut per E-Mail versendet.");
        } catch (error) {
            setEinladungFehler(error.message || "Einladung konnte nicht versendet werden.");
        } finally {
            setEinladungLaedt(false);
        }
    };

    // Mitteilungen und Abgaben werden mitgeloescht.
    const projektLoeschen = async () => {
        const frage = `Möchten Sie das Projekt „${projekt.titel}“ wirklich löschen?\n\n`
            + "Mitteilungen und Abgaben des Projekts werden ebenfalls gelöscht. "
            + "Das kann nicht rückgängig gemacht werden.";
        if (!window.confirm(frage)) return;
        setLoeschFehler("");
        setWirdGeloescht(true);
        try {
            await loescheProjekt(id);
            navigate("/my-projects");
        } catch (error) {
            setLoeschFehler(error.message || "Projekt konnte nicht gelöscht werden.");
            setWirdGeloescht(false);
        }
    };

    const loeschanfrageSenden = async () => {
        setLoeschanfrageFehler("");
        setLoeschanfrageLaedt(true);
        try {
            await sendeProjektLoeschanfrage(id);
            setLoeschanfrageGesendet(true);
        } catch (error) {
            setLoeschanfrageFehler(error.message || "Löschanfrage konnte nicht gesendet werden.");
        } finally {
            setLoeschanfrageLaedt(false);
        }
    };

    const dokumentHochladen = async (event) => {
        event.preventDefault();
        if (!datei) return;
        const form = event.currentTarget;

        setDokumentFehler("");
        setDokumentLaedt(true);
        try {
            const formData = new FormData();
            formData.append("datei", datei);
            formData.append("benutzerId", auth.id);
            formData.append("projektId", id);
            formData.append("typ", dateiTyp);
            await uploadDokument(formData);
            setDatei(null);
            form.reset();
            const liste = await getDokumenteFuerProjekt(id);
            setDokumente(liste || []);
            setKiLaedt(true);
            try {
                setKiUebersicht(await getKiUebersicht(id));
                setKiFehler("");
            } catch (error) {
                setKiFehler(error.message || "KI-Übersicht konnte nicht aktualisiert werden.");
            } finally {
                setKiLaedt(false);
            }
        } catch (error) {
            setDokumentFehler(error.message || "Dokument konnte nicht hinzugefügt werden.");
        } finally {
            setDokumentLaedt(false);
        }
    };

    const dokumentLoeschen = async (dokumentId) => {
        setDokumentFehler("");
        setDokumentLaedt(true);
        try {
            await loescheDokument(dokumentId);
            const liste = await getDokumenteFuerProjekt(id);
            setDokumente(liste || []);
            if (liste.length > 0) {
                setKiLaedt(true);
                try {
                    setKiUebersicht(await getKiUebersicht(id));
                    setKiFehler("");
                } catch (error) {
                    setKiFehler(error.message || "KI-Übersicht konnte nicht aktualisiert werden.");
                } finally {
                    setKiLaedt(false);
                }
            } else {
                setKiUebersicht(null);
            }
        } catch (error) {
            setDokumentFehler(error.message || "Dokument konnte nicht gelöscht werden.");
        } finally {
            setDokumentLaedt(false);
        }
    };

    const kategorien = kiUebersicht?.stichwoerter?.kategorien || {};
    const kategorienEintraege = Object.entries(kategorien).filter(([, wert]) => {
        if (Array.isArray(wert)) return wert.length > 0;
        if (!wert || typeof wert !== "object") return false;
        return Boolean(wert.wert) || Object.values(wert).some((liste) => Array.isArray(liste) && liste.length > 0);
    });
    const schwierigkeitsstufe = kiUebersicht?.stichwoerter?.schwierigkeitsanalyse?.stufe;
    const projektZusammenfassung = kiUebersicht?.projektZusammenfassung;
    const zusammenfassung = typeof projektZusammenfassung === "string"
        ? projektZusammenfassung
        : projektZusammenfassung?.kurzfassung || projektZusammenfassung?.einleitung;

    // Einfacher Rahmen fuer die Sonderfaelle (kein Projekt gewaehlt, Fehler, Laden)
    const Hinweis = ({ art, text }) => (
        <div>
            <Navbar />
            <div className="container py-4">
                <div className={`alert alert-${art}`}>{text}</div>
                <Link to="/projects" className="btn btn-outline-secondary">← Zu allen Projekten</Link>
            </div>
        </div>
    );

    if (!id) {
        return <Hinweis art="info" text='Bitte ein Projekt aus "Meine Projekte" oder "Alle Projekte" auswählen.' />;
    }

    if (fehler) {
        return <Hinweis art="danger" text={fehler} />;
    }

    if (!projekt) {
        return (
            <div>
                <Navbar />
                <div className="container py-4">
                    <p className="text-muted">Projekt wird geladen...</p>
                </div>
            </div>
        );
    }

    const istBeispiel = projekt.student?.benutzername === BEISPIEL_KONTO;
    // KI-Stichwoerter (nach Kategorien) und KI-Tags; alte, selbst eingetippte Schlagwoerter werden nicht mehr angezeigt
    const hatKiStichwoerter = kategorienEintraege.length > 0 || projekt.tags?.length > 0;

    // Welcher Reiter ist wirklich sichtbar? Ohne Zugriff auf einen Reiter bleibt es bei der Uebersicht.
    const kommunikationZugriff = mitteilungZugriff || chatZugriff;
    const zeigeReiter = kommunikationZugriff || anforderungZugriff;
    const aktiverReiter =
        (reiter === "abgaben" && anforderungZugriff) || (reiter === "kommunikation" && kommunikationZugriff)
            ? reiter
            : "uebersicht";
    // Im Reiter "Kommunikation": Gibt es nur eine der beiden Funktionen, wird diese gezeigt
    const aktiveKommunikation =
        kommunikationAnsicht === "chat"
            ? (chatZugriff ? "chat" : "mitteilungen")
            : (mitteilungZugriff ? "mitteilungen" : "chat");

    return (
        <div>
            <Navbar />

            {/* PDF-Ansicht als Fenster ueber der Seite (nur fuer Mitglieder erreichbar) */}
            <DokumentAnsicht dokument={ansichtDokument} onSchliessen={() => setAnsichtDokument(null)} />

            <div className="container py-4">

                <Link to="/projects" className="pd-zurueck">← Alle Projekte</Link>

                {/* Kopfbereich */}
                <section className="card pd-kopf mb-4">
                    <div className="card-body">
                        <div className="d-flex flex-column flex-md-row justify-content-between align-items-md-start gap-3">
                            <div>
                                {darfBearbeiten && (
                                    <div className="d-flex flex-wrap align-items-center gap-2 mb-2">
                                        <ProjektStatusBadge status={projekt.status} />
                                        {istBeispiel && <span className="pd-beispiel">Beispielprojekt</span>}
                                    </div>
                                )}
                                <h1 className="pd-titel">{projekt.titel}</h1>
                                {darfBearbeiten && (
                                    <div className="pd-meta">
                                        {[projekt.projektart, projekt.studiengang, projekt.fachbereich, projekt.semester]
                                            .filter(Boolean)
                                            .join(" · ") || "Keine weiteren Angaben"}
                                    </div>
                                )}
                            </div>

                            {darfBearbeiten && (
                                <div className="pd-kennzahlen">
                                    <div>
                                        <span className="pd-kennzahl">{dokumente.length}</span>
                                        <span className="pd-kennzahl-text">Dokumente</span>
                                    </div>
                                    <div>
                                        <span className="pd-kennzahl">
                                            {aktuelleGroesse}
                                            {projekt.gruppenanzahl != null && <small>/{projekt.gruppenanzahl}</small>}
                                        </span>
                                        <span className="pd-kennzahl-text">Teammitglieder</span>
                                    </div>
                                </div>
                            )}
                        </div>
                    </div>
                </section>

                {istErsteller && projekt.betreuer && projekt.status === "OFFEN" && (
                    <section className="card mb-4">
                        <div className="card-body d-flex flex-column flex-md-row justify-content-between align-items-md-center gap-3">
                            <div>
                                <h2 className="h5 mb-1">Betreuungsanfrage</h2>
                                <p className="text-muted mb-0">
                                    Einladung an {projekt.betreuer.vorname} {projekt.betreuer.name}.
                                    Falls sie nicht angekommen ist, kannst du sie erneut senden.
                                </p>
                                {einladungMeldung && <div className="text-success mt-2">{einladungMeldung}</div>}
                                {einladungFehler && <div className="text-danger mt-2">{einladungFehler}</div>}
                            </div>
                            <button
                                type="button"
                                className="btn btn-outline-primary"
                                onClick={einladungErneutSenden}
                                disabled={einladungLaedt}
                            >
                                {einladungLaedt ? "Wird gesendet..." : "Einladung erneut senden"}
                            </button>
                        </div>
                    </section>
                )}

                {/* Betreuung: Grund einer Ablehnung (fuer das Team), spaeter auch Co-Betreuung und Uebergabe.
                    Die Komponente entscheidet selbst, was die angemeldete Person sehen darf. */}
                <ProjektBetreuung projekt={projekt} projektId={id} istTeam={darfBearbeiten} />

                {/* Reiter nur fuer Personen mit Zugriff (Team und Betreuung) */}
                {zeigeReiter && (
                    <div className="pd-reiter" role="tablist">
                        <button
                            type="button"
                            role="tab"
                            aria-selected={aktiverReiter === "uebersicht"}
                            className={`pd-reiter-knopf ${aktiverReiter === "uebersicht" ? "pd-reiter-aktiv" : ""}`}
                            onClick={() => setReiter("uebersicht")}
                        >
                            Übersicht
                        </button>
                        {kommunikationZugriff && (
                            <button
                                type="button"
                                role="tab"
                                aria-selected={aktiverReiter === "kommunikation"}
                                className={`pd-reiter-knopf ${aktiverReiter === "kommunikation" ? "pd-reiter-aktiv" : ""}`}
                                onClick={() => setReiter("kommunikation")}
                                title="Mitteilungen (wichtig und verbindlich) und Chat (schnelle Absprachen). Grüne Zahl = neue, noch nicht gelesene Chat-Nachrichten"
                            >
                                Kommunikation
                                {mitteilungZugriff && <span className="pd-reiter-zahl">{mitteilungAnzahl}</span>}
                                {chatUngelesen > 0 && (
                                    <span className="pd-reiter-zahl pd-reiter-zahl-gruen">{chatUngelesen}</span>
                                )}
                            </button>
                        )}
                        {anforderungZugriff && (
                            <button
                                type="button"
                                role="tab"
                                aria-selected={aktiverReiter === "abgaben"}
                                className={`pd-reiter-knopf ${aktiverReiter === "abgaben" ? "pd-reiter-aktiv" : ""}`}
                                onClick={() => setReiter("abgaben")}
                                title="Zahl = Abgaben, bei denen Sie gerade etwas tun müssen"
                            >
                                Abgaben
                                <span className="pd-reiter-zahl">{offeneAbgaben} offen</span>
                            </button>
                        )}
                    </div>
                )}

                {/* Abgaben: bleibt immer geladen (fuer die Zahl im Reiter), wird aber nur im Reiter angezeigt */}
                <div className={aktiverReiter === "abgaben" ? "" : "d-none"}>
                    <ProjektAnforderungen
                        projektId={id}
                        onGeladen={(anzahl) => {
                            setAnforderungZugriff(true);
                            setOffeneAbgaben(anzahl);
                        }}
                        onKeinZugriff={() => setAnforderungZugriff(false)}
                        onEingereicht={ladeDokumente}
                    />
                </div>

                {/* Kommunikation: Mitteilungen und Chat in einem Reiter mit Umschalter.
                    Beide Bereiche bleiben immer geladen (fuer die Zahl im Reiter und Live-Nachrichten). */}
                <div className={aktiverReiter === "kommunikation" ? "" : "d-none"}>
                    {mitteilungZugriff && chatZugriff && (
                        <div className="d-flex flex-wrap align-items-center gap-3 mb-3">
                            <div className="btn-group" role="group" aria-label="Mitteilungen oder Chat anzeigen">
                                <button
                                    type="button"
                                    className={`btn ${aktiveKommunikation === "mitteilungen" ? "btn-primary" : "btn-outline-primary"}`}
                                    aria-pressed={aktiveKommunikation === "mitteilungen"}
                                    onClick={() => setKommunikationAnsicht("mitteilungen")}
                                >
                                    Mitteilungen ({mitteilungAnzahl})
                                </button>
                                <button
                                    type="button"
                                    className={`btn ${aktiveKommunikation === "chat" ? "btn-primary" : "btn-outline-primary"}`}
                                    aria-pressed={aktiveKommunikation === "chat"}
                                    onClick={() => setKommunikationAnsicht("chat")}
                                >
                                    Chat
                                </button>
                            </div>
                            <small className="text-muted">
                                {aktiveKommunikation === "mitteilungen"
                                    ? "Wichtiges und Verbindliches – mit Kategorie und E-Mail-Benachrichtigung."
                                    : "Schnelle Absprachen zwischen Team und Betreuung."}
                            </small>
                        </div>
                    )}

                    <div className={aktiveKommunikation === "mitteilungen" ? "" : "d-none"}>
                        <ProjektMitteilungen
                            projektId={id}
                            istTeam={darfBearbeiten}
                            onGeladen={(anzahl) => {
                                setMitteilungZugriff(true);
                                setMitteilungAnzahl(anzahl);
                            }}
                            onKeinZugriff={() => setMitteilungZugriff(false)}
                        />
                    </div>

                    <div className={aktiveKommunikation === "chat" ? "" : "d-none"}>
                        <ProjektChat
                            projektId={id}
                            istAktiv={aktiverReiter === "kommunikation" && aktiveKommunikation === "chat"}
                            onUngelesen={setChatUngelesen}
                            onZugriff={() => setChatZugriff(true)}
                            onKeinZugriff={() => setChatZugriff(false)}
                        />
                    </div>
                </div>

                <div className={`row g-4 ${aktiverReiter === "uebersicht" ? "" : "d-none"}`}>

                    {/* Linke Spalte */}
                    <div className="col-lg-8 d-flex flex-column gap-4">

                        <div className="card">
                            <div className="card-body">
                                <div className="d-flex justify-content-between align-items-center gap-2 mb-3">
                                    <h4 className="pd-abschnitt mb-0">
                                        {bearbeitung ? "Projekt bearbeiten" : "Projektbeschreibung"}
                                    </h4>
                                    {darfBearbeiten && !bearbeitung && (
                                        <button className="btn btn-sm btn-outline-primary" onClick={() => setBearbeitung(true)}>
                                            Projekt bearbeiten
                                        </button>
                                    )}
                                </div>
                                {bearbeitung ? (
                                    <form onSubmit={speichereProjekt}>
                                        {projektFehler && <div className="alert alert-danger py-2">{projektFehler}</div>}
                                        <label className="form-label" htmlFor="pd-projekt-titel">Projekttitel</label>
                                        <input
                                            id="pd-projekt-titel"
                                            className="form-control mb-3"
                                            value={projektForm.titel}
                                            onChange={(event) => setProjektForm({ ...projektForm, titel: event.target.value })}
                                            required
                                        />
                                        <label className="form-label" htmlFor="pd-projekt-beschreibung">Beschreibung</label>
                                        <textarea
                                            id="pd-projekt-beschreibung"
                                            className="form-control mb-3"
                                            rows="4"
                                            value={projektForm.beschreibung}
                                            onChange={(event) => setProjektForm({ ...projektForm, beschreibung: event.target.value })}
                                        />

                                        <div className="row g-3 mb-3">
                                            <div className="col-md-6">
                                                <label className="form-label">Fachbereich</label>
                                                <AuswahlFeld
                                                    value={projektForm.fachbereich}
                                                    onChange={(wert) => setProjektForm(nachFachbereichWechsel(projektForm, wert))}
                                                    optionen={FACHBEREICHE}
                                                    placeholder="Auswählen oder eintippen"
                                                />
                                            </div>
                                            <div className="col-md-6">
                                                <label className="form-label">Studiengang</label>
                                                <AuswahlFeld
                                                    value={projektForm.studiengang}
                                                    onChange={(wert) => setProjektForm(nachStudiengangWechsel(projektForm, wert))}
                                                    optionen={studiengaengeFuer(projektForm.fachbereich)}
                                                    placeholder="Auswählen oder eintippen"
                                                />
                                            </div>
                                            <div className="col-md-6">
                                                <label className="form-label">Projektart</label>
                                                <AuswahlFeld
                                                    value={projektForm.projektart}
                                                    onChange={(wert) => setProjektForm({ ...projektForm, projektart: wert })}
                                                    optionen={projektartenFuer(projektForm.fachbereich, projektForm.studiengang)}
                                                    placeholder="Auswählen oder eintippen"
                                                />
                                            </div>
                                            <div className="col-md-6">
                                                <label className="form-label">Semester</label>
                                                <AuswahlFeld
                                                    value={projektForm.semester}
                                                    onChange={(wert) => setProjektForm({ ...projektForm, semester: wert })}
                                                    optionen={SEMESTER}
                                                    placeholder="Auswählen oder eintippen"
                                                />
                                            </div>
                                            <div className="col-md-6">
                                                <label className="form-label" htmlFor="pd-projekt-gruppe">Gruppengröße</label>
                                                <select
                                                    id="pd-projekt-gruppe"
                                                    className="form-select"
                                                    value={projektForm.gruppenanzahl}
                                                    onChange={(event) => setProjektForm({ ...projektForm, gruppenanzahl: event.target.value })}
                                                >
                                                    {projektForm.gruppenanzahl === "" && <option value="">– nicht festgelegt –</option>}
                                                    {GRUPPENGROESSEN.map((anzahl) => (
                                                        <option key={anzahl} value={String(anzahl)} disabled={anzahl < aktuelleGroesse}>
                                                            {anzahl} {anzahl === 1 ? "Person" : "Personen"}
                                                        </option>
                                                    ))}
                                                </select>
                                                <div className="form-text">
                                                    Mindestens {aktuelleGroesse} (aktuelle Teamgröße).
                                                </div>
                                            </div>
                                            {darfBearbeiten && (!projekt.betreuer || betreuerKannGeaendertWerden) && (
                                                <div className="col-md-6">
                                                    <label className="form-label" htmlFor="pd-projekt-betreuer">
                                                        {betreuerKannGeaendertWerden
                                                            ? "Anderen Betreuer auswählen"
                                                            : "Betreuer:in zuweisen (optional)"}
                                                    </label>
                                                    <select
                                                        id="pd-projekt-betreuer"
                                                        className="form-select"
                                                        value={betreuerAuswahl}
                                                        onChange={(event) => setBetreuerAuswahl(event.target.value)}
                                                        disabled={professoren.filter(
                                                            (professor) => professor.id !== projekt.betreuer?.id
                                                        ).length === 0}
                                                    >
                                                        <option value="">
                                                            {betreuerKannGeaendertWerden
                                                                ? "Neuen Betreuer auswählen"
                                                                : "Noch keinen Betreuer zuweisen"}
                                                        </option>
                                                        {professoren
                                                            .filter((professor) => professor.id !== projekt.betreuer?.id)
                                                            .map((professor) => (
                                                                <option key={professor.id} value={professor.id}>
                                                                    {professor.vorname} {professor.name}
                                                                </option>
                                                            ))}
                                                    </select>
                                                    {betreuerLadeFehler
                                                        ? <div className="form-text text-danger">{betreuerLadeFehler}</div>
                                                        : !betreuerKannGeaendertWerden && (
                                                            <div className="form-text">
                                                                Beim Speichern wird eine Betreuungsanfrage per E-Mail gesendet.
                                                            </div>
                                                        )}
                                                </div>
                                            )}
                                        </div>
                                        <div className="d-flex gap-2">
                                            <button className="btn btn-primary" type="submit" disabled={speichertProjekt}>
                                                {speichertProjekt ? "Speichert..." : "Speichern"}
                                            </button>
                                            <button className="btn btn-outline-secondary" type="button" onClick={() => {
                                                setProjektForm(formularAusProjekt(projekt));
                                                setBetreuerAuswahl("");
                                                setBearbeitung(false);
                                                setProjektFehler("");
                                            }}>
                                                Abbrechen
                                            </button>
                                        </div>
                                    </form>
                                ) : (
                                    <p className="pd-text mb-0">
                                        {projekt.beschreibung || "Keine Beschreibung hinterlegt."}
                                    </p>
                                )}
                            </div>
                        </div>

                        <div className={`card pd-ki ${kiLaedt ? "pd-ki-laedt" : ""}`}>
                            <div className="card-body">
                                <div className="mb-3">
                                    <h4 className="pd-abschnitt mb-0">
                                        <span className="pd-ki-symbol">✦</span> KI-Zusammenfassung
                                    </h4>
                                </div>

                                {kiFehler && <div className="alert alert-warning py-2 mb-2">{kiFehler}</div>}

                                {kiLaedt ? (
                                    <p className="text-muted mb-0">Die KI liest die Projektunterlagen...</p>
                                ) : projektZusammenfassung && typeof projektZusammenfassung === "object" ? (
                                    <>
                                        {projektZusammenfassung.kurzfassung && (
                                            <p className="pd-text fw-semibold">{projektZusammenfassung.kurzfassung}</p>
                                        )}
                                        {projektZusammenfassung.einleitung && (
                                            <p className="pd-text">{projektZusammenfassung.einleitung}</p>
                                        )}
                                        {Array.isArray(projektZusammenfassung.hauptteil) && projektZusammenfassung.hauptteil.map((abschnitt, index) => (
                                            <section className="mb-3" key={abschnitt.schluessel || index}>
                                                {abschnitt.titel && <h5 className="h6 fw-bold">{abschnitt.titel}</h5>}
                                                {abschnitt.inhalt && <p className="pd-text">{abschnitt.inhalt}</p>}
                                                {Array.isArray(abschnitt.stichpunkte) && abschnitt.stichpunkte.length > 0 && (
                                                    <ul className="mb-0">
                                                        {abschnitt.stichpunkte.map((punkt, punktIndex) => (
                                                            <li key={punktIndex}>{punkt}</li>
                                                        ))}
                                                    </ul>
                                                )}
                                            </section>
                                        ))}
                                        {projektZusammenfassung.schluss?.fazit && (
                                            <p className="pd-text mb-0">{projektZusammenfassung.schluss.fazit}</p>
                                        )}
                                    </>
                                ) : zusammenfassung ? (
                                    <p className="pd-text mb-0">{zusammenfassung}</p>
                                ) : (
                                    <p className="text-muted mb-0">
                                        Noch keine Zusammenfassung verfügbar. Die KI erstellt sie aus den
                                        Projektunterlagen.
                                    </p>
                                )}
                            </div>
                        </div>

                        {darfBearbeiten && (
                            <div className="card">
                                <div className="card-body">
                                    <h4 className="pd-abschnitt">Dokumente</h4>
                                    {dokumentFehler && <div className="alert alert-warning py-2">{dokumentFehler}</div>}

                                    {dokumente.length > 0 ? (
                                        <div className="d-flex flex-column gap-2 mb-3">
                                            {dokumente.map((dok) => (
                                                <div className="pd-dokument" key={dok.id}>
                                                    <span className="pd-dokument-symbol">
                                                        {dok.dateiName?.split(".").pop()?.toUpperCase() || "DOC"}
                                                    </span>

                                                    <div className="flex-grow-1 min-w-0">
                                                        <div className="pd-dokument-name text-truncate" title={dok.dateiName}>
                                                            {dok.dateiName}
                                                        </div>
                                                        <span className="badge bg-secondary">
                                                            {DOKUMENT_TYP_LABEL[dok.typ] || dok.typ}
                                                        </span>
                                                    </div>

                                                    {dok.dateiName?.toLowerCase().endsWith(".pdf") && (
                                                        <button
                                                            className="btn btn-sm btn-primary flex-shrink-0"
                                                            onClick={() => setAnsichtDokument(dok)}
                                                        >
                                                            Ansehen
                                                        </button>
                                                    )}
                                                    <button
                                                        className="btn btn-sm btn-outline-primary flex-shrink-0"
                                                        onClick={() =>
                                                            downloadDokument(dok.id, dok.dateiName).catch(() =>
                                                                setDokumentFehler("Das Dokument konnte nicht heruntergeladen werden.")
                                                            )
                                                        }
                                                    >
                                                        Herunterladen
                                                    </button>
                                                    <button
                                                        className="btn btn-sm btn-outline-danger flex-shrink-0"
                                                        onClick={() => {
                                                            if (window.confirm(`Dokument „${dok.dateiName}“ wirklich löschen?`)) {
                                                                dokumentLoeschen(dok.id);
                                                            }
                                                        }}
                                                        disabled={dokumentLaedt}
                                                    >
                                                        Löschen
                                                    </button>
                                                </div>
                                            ))}
                                        </div>
                                    ) : (
                                        <p className="text-muted">Noch keine Dokumente hochgeladen.</p>
                                    )}

                                    <form className="row g-2 align-items-end" onSubmit={dokumentHochladen}>
                                        <div className="col-md-5">
                                            <label className="form-label" htmlFor="pd-dokument">Datei hinzufügen</label>
                                            <input
                                                id="pd-dokument"
                                                className="form-control"
                                                type="file"
                                                accept=".pdf,.docx,.txt"
                                                onChange={(event) => setDatei(event.target.files?.[0] || null)}
                                                required
                                            />
                                        </div>
                                        <div className="col-md-4">
                                            <label className="form-label" htmlFor="pd-dokument-typ">Dokumenttyp</label>
                                            <select
                                                id="pd-dokument-typ"
                                                className="form-select"
                                                value={dateiTyp}
                                                onChange={(event) => setDateiTyp(event.target.value)}
                                            >
                                                {Object.entries(DOKUMENT_TYP_OPTIONEN).map(([wert, label]) => (
                                                    <option key={wert} value={wert}>{label}</option>
                                                ))}
                                            </select>
                                        </div>
                                        <div className="col-md-3">
                                            <button className="btn btn-primary w-100" type="submit" disabled={dokumentLaedt || !datei}>
                                                {dokumentLaedt ? "Verarbeitet..." : "Hinzufügen"}
                                            </button>
                                        </div>
                                    </form>
                                </div>
                            </div>
                        )}

                        {/* KI-Stichwoerter und KI-Tags nur anzeigen, wenn vorhanden */}
                        {hatKiStichwoerter && (
                            <div className={`card ${kiLaedt ? "pd-ki-laedt" : ""}`}>
                                <div className="card-body">
                                    <h4 className="pd-abschnitt">KI-Stichwörter & Tags</h4>
                                    {kategorienEintraege.length > 0 && (
                                        <>
                                            {schwierigkeitsstufe && (
                                                <p className="mb-3">
                                                    <strong>Schwierigkeit:</strong> {schwierigkeitsstufe}
                                                </p>
                                            )}
                                            {kategorienEintraege.map(([key, wert]) => (
                                                <details className="mb-2" key={key}>
                                                    <summary className="h6 fw-bold">{KATEGORIE_LABEL[key] || key}</summary>
                                                    <div className="pt-2">
                                                        {key === "technologien" && wert && typeof wert === "object" && !Array.isArray(wert) ? (
                                                            Object.entries(wert).map(([unterkey, liste]) => (
                                                                Array.isArray(liste) && liste.length > 0 && (
                                                                    <div className="mb-2" key={unterkey}>
                                                                        <small className="text-muted d-block mb-1">{TECH_LABEL[unterkey] || unterkey}</small>
                                                                        <StichwortBadges items={liste} />
                                                                    </div>
                                                                )
                                                            ))
                                                        ) : Array.isArray(wert) ? (
                                                            <StichwortBadges items={wert} />
                                                        ) : wert?.wert ? (
                                                            <StichwortBadges items={[wert]} />
                                                        ) : null}
                                                    </div>
                                                </details>
                                            ))}
                                        </>
                                    )}
                                    {projekt.tags?.length > 0 && (
                                        <div className={kategorienEintraege.length > 0 ? "mt-3 pt-3 border-top" : ""}>
                                            {kategorienEintraege.length > 0 && <h5 className="h6 fw-bold">Projekt-Tags</h5>}
                                            {projekt.tags?.map((tag) => (
                                                <span className="badge bg-info me-2 mb-1" key={tag.id}>
                                                    {tag.name}
                                                </span>
                                            ))}
                                        </div>
                                    )}
                                </div>
                            </div>
                        )}
                    </div>

                    {/* Rechte Spalte */}
                    <div className="col-lg-4 d-flex flex-column gap-4">
                        {(darfBearbeiten || istBetreuer) && (
                            <>
                                <div className="card">
                                    <div className="card-body">
                                        <h5 className="pd-abschnitt">Projektinformationen</h5>

                                        <dl className="pd-infos mb-0">
                                            <dt>Status</dt>
                                            <dd><ProjektStatusBadge status={projekt.status} /></dd>

                                            <dt>Semester</dt>
                                            <dd>{projekt.semester || "–"}</dd>

                                            <dt>Fachbereich</dt>
                                            <dd>{projekt.fachbereich || "–"}</dd>

                                            <dt>Studiengang</dt>
                                            <dd>{projekt.studiengang || "–"}</dd>

                                            <dt>Projektart</dt>
                                            <dd>{projekt.projektart || "–"}</dd>

                                            <dt>Gruppengröße</dt>
                                            <dd>{projekt.gruppenanzahl != null ? `${projekt.gruppenanzahl} Personen` : "–"}</dd>
                                        </dl>

                                        {darfLoeschanfrageSenden && (
                                            <div className="mt-3 pt-3 border-top">
                                                <p className="text-muted mb-2">
                                                    Nur die Betreuung (Betreuer:in oder Co-Betreuung) kann das Projekt löschen.
                                                </p>
                                                {loeschanfrageFehler && (
                                                    <div className="alert alert-danger py-2">{loeschanfrageFehler}</div>
                                                )}
                                                {loeschanfrageGesendet ? (
                                                    <div className="alert alert-success py-2 mb-0">
                                                        Die Löschanfrage wurde an die Betreuung gesendet.
                                                    </div>
                                                ) : (
                                                    <button
                                                        type="button"
                                                        className="btn btn-outline-primary w-100"
                                                        onClick={loeschanfrageSenden}
                                                        disabled={loeschanfrageLaedt}
                                                    >
                                                        {loeschanfrageLaedt ? "Wird gesendet..." : "Löschanfrage senden"}
                                                    </button>
                                                )}
                                            </div>
                                        )}
                                        {darfProjektLoeschen && (
                                            <div className="mt-3 pt-3 border-top">
                                                {loeschFehler && <div className="alert alert-danger py-2">{loeschFehler}</div>}
                                                <button
                                                    type="button"
                                                    className="btn btn-sm btn-outline-danger w-100"
                                                    onClick={projektLoeschen}
                                                    disabled={wirdGeloescht}
                                                >
                                                    {wirdGeloescht ? "Wird gelöscht..." : "Projekt löschen"}
                                                </button>
                                            </div>
                                        )}
                                    </div>
                                </div>

                                {darfBearbeiten && (
                                    <div className="card">
                                        <div className="card-body">
                                            <div className="d-flex justify-content-between align-items-center mb-3">
                                                <h5 className="pd-abschnitt mb-0">Team</h5>

                                                {projekt.gruppenanzahl != null && (
                                                    <span className={`badge ${maxErreicht ? "bg-secondary" : "bg-primary"}`}>
                                                        {aktuelleGroesse} / {projekt.gruppenanzahl}
                                                    </span>
                                                )}
                                            </div>

                                            <div className="pd-person">
                                                <span className="pd-avatar">
                                                    {initialen(projekt.student?.vorname, projekt.student?.name)}
                                                </span>
                                                <div>
                                                    <div className="pd-person-name">
                                                        {projekt.student
                                                            ? `${projekt.student.vorname} ${projekt.student.name}`
                                                            : "–"}
                                                    </div>
                                                    <div className="pd-person-rolle">Ersteller:in</div>
                                                </div>
                                            </div>

                                            <div className="pd-person">
                                                <span className={`pd-avatar ${betreuerAnzeigen ? "pd-avatar-betreuer" : "pd-avatar-leer"}`}>
                                                    {betreuerAnzeigen
                                                        ? initialen(projekt.betreuer.vorname, projekt.betreuer.name)
                                                        : "?"}
                                                </span>
                                                <div>
                                                    <div className="pd-person-name">
                                                        {betreuerAnzeigen
                                                            ? `${projekt.betreuer.vorname} ${projekt.betreuer.name}`
                                                            : "Noch nicht zugewiesen"}
                                                    </div>
                                                    <div className="pd-person-rolle">Betreuer:in</div>
                                                </div>
                                            </div>

                                            {mitglieder.map((m) => (
                                                <div className="pd-person" key={m.studentId}>
                                                    <span className="pd-avatar">{initialen(m.vorname, m.name)}</span>
                                                    <div className="flex-grow-1">
                                                        <div className="pd-person-name">{m.vorname} {m.name}</div>
                                                        <div className="pd-person-rolle">Teammitglied</div>
                                                    </div>

                                                    {istErsteller && (
                                                        <button
                                                            className="btn btn-sm btn-outline-danger"
                                                            onClick={() => handleEntfernen(m.studentId)}
                                                            title="Aus dem Team entfernen"
                                                        >
                                                            ✕
                                                        </button>
                                                    )}
                                                </div>
                                            ))}

                                            {mitglieder.length === 0 && (
                                                <p className="text-muted small mt-2 mb-0">Noch keine weiteren Teammitglieder.</p>
                                            )}

                                            {istErsteller && (
                                                <div className="mt-3 pt-3 border-top">
                                                    {mitgliedFehler && (
                                                        <div className="alert alert-danger py-2">{mitgliedFehler}</div>
                                                    )}

                                                    {maxErreicht ? (
                                                        <p className="text-muted small mb-0">
                                                            Maximale Gruppengröße erreicht ({aktuelleGroesse}/{projekt.gruppenanzahl}).
                                                        </p>
                                                    ) : (
                                                        <>
                                                            <label className="form-label" htmlFor="pd-team-suche">
                                                                Studierende hinzufügen
                                                            </label>
                                                            <input
                                                                id="pd-team-suche"
                                                                type="text"
                                                                className="form-control mb-2"
                                                                placeholder="Name suchen..."
                                                                value={suche}
                                                                onChange={(e) => setSuche(e.target.value)}
                                                            />

                                                            {gefilterteStudenten.length > 0 && (
                                                                <ul className="list-group">
                                                                    {gefilterteStudenten.map((s) => (
                                                                        <li
                                                                            className="list-group-item d-flex justify-content-between align-items-center"
                                                                            key={s.id}
                                                                        >
                                                                            {s.vorname} {s.name}

                                                                            <button
                                                                                className="btn btn-sm btn-outline-primary"
                                                                                onClick={() => handleHinzufuegen(s.id)}
                                                                            >
                                                                                + Hinzufügen
                                                                            </button>
                                                                        </li>
                                                                    ))}
                                                                </ul>
                                                            )}
                                                        </>
                                                    )}
                                                </div>
                                            )}
                                        </div>
                                    </div>
                                )}
                            </>
                        )}
                    </div>
                </div>
            </div>
        </div>
    );
}

export default ProjectDetails;