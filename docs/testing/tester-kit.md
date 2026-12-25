# Tester kit

One page for a person with an Android phone and no computer. [Italiano](#italiano) below. For whoever runs the campaign: [device matrix](device-matrix.md), rows S1, S5, S6 and S59.

## English

**What you need:** a phone with Android 11 or later, 40 minutes, a place to walk outdoors. A heart-rate strap is optional.

**What you send:** one small file per test, the *diagnostics report*. It says how the recording went: times, distance, gaps, battery, the model of the phone, the heart rate if you used a strap. **It does not say where you were.** Do not send the GPX or the "raw file": they hold your route. Send the report to the person who gave you the app, not in a public place.

### Install

1. Open the release page you were given on the phone and download the `.apk` file.
2. Open the file. Android asks whether your browser may install apps: allow it, install, then turn that off again.
3. Open Averyn and go through the first pages. Choose **Precise** location, then **Allow all the time**: test 2 needs it.
4. In the settings of the phone, set the battery use of Averyn to **Unrestricted**. If you cannot find it, say so.

### Test 1: a normal walk (S1)

1. Outdoors, tap **Walk**, wait for the GPS, walk for at least 10 minutes with the screen on.
2. Hold **Hold to finish** for a second.
3. **Activities** tab, *On this device*, the walk: **Send diagnostics**, and choose how to send it to the person who gave you the app.

### Test 2: the app is stopped (S5)

1. Start a walk. After 3 minutes open the settings of the phone, Apps, Averyn, **Force stop**.
2. Wait 30 seconds, open Averyn again. Does the recording go on by itself, or does it ask?
3. Walk 3 more minutes, finish, send the diagnostics.

### Test 3: the phone restarts (S6)

1. Start a walk. After 3 minutes restart the phone, without stopping the recording first.
2. After the restart, tap the notification of Averyn, or open the app.
3. Walk 3 more minutes, finish, send the diagnostics.

### Test 4, optional: the distance (S59)

Only if you have a running track (400 m a lap in the inside lane) or a path you measured beforehand.

1. Walk at least 2 km (5 laps), start and finish exactly at the mark, send the diagnostics.
2. If you can, do it again running.
3. Write the exact length of the course with each file: without it the test cannot be closed.

With each file write: which test, what you saw, anything odd. "It asked me and I was not sure what to choose" is a useful answer.

## Italiano

**Che cosa serve:** un telefono con Android 11 o successivo, 40 minuti, un posto dove camminare all'aperto. La fascia cardio è facoltativa.

**Che cosa mandi:** un piccolo file per ogni prova, il *report diagnostico*. Dice com'è andata la registrazione: tempi, distanza, interruzioni, batteria, modello del telefono, battito se hai usato una fascia. **Non dice dove sei stato.** Non mandare il GPX né il "file grezzo": contengono il tuo percorso. Manda il report a chi ti ha dato l'app, non in un posto pubblico.

### Installazione

1. Dal telefono apri la pagina che hai ricevuto e scarica il file `.apk`.
2. Apri il file. Android chiede se il browser può installare app: consenti, installa, poi togli il permesso.
3. Apri Averyn e segui le prime pagine. Scegli la posizione **Precisa**, poi **Consenti sempre**: serve alla prova 2.
4. Nelle impostazioni del telefono metti l'uso della batteria di Averyn su **Senza limitazioni**. Se non lo trovi, scrivimelo.

### Prova 1: una camminata normale (S1)

1. All'aperto tocca **Camminata**, aspetta il GPS e cammina per almeno 10 minuti con lo schermo acceso.
2. Tieni premuto il pulsante per finire per un secondo.
3. Scheda **Attività**, *Su questo dispositivo*, la camminata: **Manda la diagnostica**, e scegli come mandarla a chi ti ha dato l'app.

### Prova 2: l'app viene fermata (S5)

1. Avvia una camminata. Dopo 3 minuti apri le impostazioni del telefono, App, Averyn, **Termina** (o *Arresto forzato*).
2. Aspetta 30 secondi e riapri Averyn. La registrazione riprende da sola o ti chiede qualcosa?
3. Cammina altri 3 minuti, finisci, manda la diagnostica.

### Prova 3: il telefono si riavvia (S6)

1. Avvia una camminata. Dopo 3 minuti riavvia il telefono, senza fermare prima la registrazione.
2. Dopo il riavvio tocca la notifica di Averyn, o apri l'app.
3. Cammina altri 3 minuti, finisci, manda la diagnostica.

### Prova 4, facoltativa: la distanza (S59)

Solo se hai una pista di atletica (400 m a giro in corsia interna) o un percorso che hai misurato prima.

1. Cammina per almeno 2 km (5 giri), parti e finisci esattamente sul segno, manda la diagnostica.
2. Se puoi, ripeti correndo.
3. Con ogni file scrivi la lunghezza esatta del percorso: senza, la prova non si può chiudere.

Con ogni file scrivi: quale prova, che cosa hai visto, qualunque stranezza. "Mi ha chiesto una cosa e non sapevo che cosa scegliere" è una risposta utile.

## For whoever receives the reports

```sh
./gradlew -q :tools:campaign:run --args="evaluate /path/diagnostics.json --row S5"
```

- **S59:** needs `--ref-distance-m`, the length of the course.
- **S1:** the app checks its own GPX and the report says how it went, so the route is never asked for.
- **S5:** the instant of the kill is read from the report (`processExits`) when the phone recorded exactly one; otherwise the row stays `MANUAL`.
- **S6:** decided from the report alone.
- Keep the reports in a private folder. Delete them when the campaign is over, or when the tester asks.
