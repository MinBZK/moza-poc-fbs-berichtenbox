---
paths:
  - "**/src/main/resources/db/**"
  - "**/*Entity.kt"
  - "**/opslag/**"
  - "services/berichtenmagazijn/src/test/**"
  - "demo/magazijn-simulator/src/test/**"
---

# Database & migraties

Geldt voor het berichtenmagazijn en de magazijn-simulator, de twee modules met een eigen
PostgreSQL-schema. De subagent `migratie-reviewer` toetst hierop; `/nieuwe-migratie` volgt ze bij het
aanmaken.

- **Surrogate PK per tabel:** elke tabel heeft `id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY`. Business-keys (UUID's, OIN, etc.) zijn unique-constrained kolommen, nooit PK.
- **FK's op surrogate PK:** child-tabellen verwijzen via `<parent>_db_id BIGINT` naar `parent.id`, niet via de business-key. JPA-relatie: `@ManyToOne(LAZY) @JoinColumn(name = "<parent>_db_id")`.
- **FK's zonder `ON DELETE CASCADE` tenzij opzettelijk:** soft-delete is de default voor `berichten`; CASCADE ondergraaft de soft-delete-semantiek en is een voetkanon als ooit hard-delete wordt toegevoegd. Default = RESTRICT.
- **Flyway migraties zijn immutable na toepassing:** wijzig een bestaande `V*.sql` nooit; voeg een nieuwe `V(N+1)__...sql` toe. Lokale rollback-scripts staan onder `src/main/resources/db/rollback/V*.sql` (handmatig draaien + `flyway_schema_history`-rij opruimen).
- **Test-cleanup volgorde** met RESTRICT-FK's: child-tabellen eerst (`statusRepository.deleteAll()` → `bijlageRepository.deleteAll()` → `berichtRepository.deleteAll()`).
- **`@Lob byte[]` NIET op PostgreSQL:** mapt naar `oid` (Large Object) i.p.v. `bytea`. Hibernate 6 default mapping (`byte[]` zonder annotatie) → VARBINARY → BYTEA is correct.
