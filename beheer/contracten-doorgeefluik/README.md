# Doorgeefluik voor de FSC-contracten

Het magazijnportaal toont onder *Aansluiting* de FSC-contracten van het magazijn. Die staan bij de
FSC-manager. Diens interne API kent geen rol die alleen mag lezen: wie er met een certificaat van de
interne CA bij komt, kan ook contracten tekenen en intrekken. Daarom heeft het portaal dat certificaat
niet. Het staat in dit doorgeefluik, een gewone haproxy met één toegestaan verzoek:
`GET /v1/contracts`, met het token van het portaal.

```
magazijnportaal ──token──▶ doorgeefluik ──mTLS──▶ FSC-manager (interne API, :9443)
```

Alleen nodig als het magazijn FSC gebruikt. [`haproxy.cfg`](haproxy.cfg) beschrijft de instellingen en de
drie bestanden die het nodig heeft.

- **Naast de manager**, in hetzelfde cluster of netwerk, en alleen bereikbaar voor het portaal.
- **Een eigen clientcertificaat** van de interne CA, dus niet dat van de manager of de controller. Dan is
  het los in te trekken.
- **Het portaal** krijgt het adres in `MAGAZIJN_CONTRACTEN_URL`. Het gebruikt hetzelfde
  `BEHEERPORTAAL_TOKEN` als voor de beheerpoort van het magazijn, en over `http://` alleen met
  `FBS_BEHEERPOORT_TLS=podnetwerk`.

`.github/scripts/test-contracten-doorgeefluik.sh` toetst wat er wel en niet doorheen gaat.
