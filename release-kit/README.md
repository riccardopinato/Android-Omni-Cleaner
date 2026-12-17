# Factory Release Kit v1 — Android Omni Cleaner

Stato: ADOTTATO COME INVENTARIO / NON STORE READY. Contratto centrale: https://github.com/riccardopinato/App-Factory-Core/tree/b2ccbf651e27dcd27055e1bde00853df1e972a10/release-kit/v1

Nessuna dichiarazione giuridica, runtime o Store è certificata dal solo manifest. Non vengono aggiunte dipendenze SDK, permessi, firme, cloud, modifiche del comportamento o accessi ai dati.

## Riferimenti specifici esistenti

- privacy_in_app: NON DISPONIBILE / da collegare (null)
- data_inventory: `DATA_SAFETY.md`
- release_checklist: `STEP10_STORE_RELEASE_CERTIFICATION.md`
- store_listing: `PLAY_STORE_LISTING_DRAFT.md`
- Policy pubblica HTTPS: NON VERIFICATA (null)
- Canale supporto esterno verificato: NON VERIFICATO (null)

## Rischi e attività specifiche

- La privacy policy PRIVACY_POLICY.md contiene TODO_EXTERNAL per URL, editore e recapito: non pubblicarla senza dati effettivi.
- Data safety e MANAGE_EXTERNAL_STORAGE richiedono inventario dell'exact-AAB e dichiarazioni Play.
- La release RC2 non possiede ancora attestazione di firma production/QA fisica associata allo stesso artifact.
- AdMob/UMP e acquisto lifetime richiedono credenziali/servizi reali e test; nessuna modifica automatica ai flussi di cancellazione file.
- La UI include flussi Privacy/Pro, ma il collegamento a una policy pubblica non è stato certificato: privacy_in_app resta null.

## CI e stato

`.github/workflows/android-ci.yml` esegue il validatore centrale SHA-pinned `b2ccbf651e27dcd27055e1bde00853df1e972a10`. Il controllo registra solo validità strutturale.
`--require-ready` deve fallire finché resta un gate applicabile NOT_VERIFIED/BLOCKED/FAIL.
AppLab, test Android/Flutter, QA su dispositivi fisici, Play Store e policy legali rimangono prove separate.

App main prima dell'adozione: `f8e404940e2e9f7ac9bb271d9cc487d8df7ec8f1`; non usare questo SHA come firma, artifact o validazione runtime.

## Checklist Play per i permessi a rischio e Ads (9 dicembre 2026)

[Handoff tecnico permessi / FGS / UMP / Billing](../docs/PLAY_PERMISSIONS_AND_ADS_HANDOFF_2026-12-09.md). Preparazione basata sul sorgente, non permessi Play approvati o prove physical.
