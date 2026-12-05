# fgv-revival-migration

The one-time migration of the guide, `FGV_JK_Nyuppsättningsguide_v5.docx`, into Nyuppsättning as its first draft.
It is the only data Nyuppsättning migrates: revivals start fresh, and the sample data in `fgv-revival-server` never
reaches production.

Everything goes through the GraphQL API that the guide editor in Nyuppsättning Web uses (`guideDraftStart`,
`guideIntroductionUpdate`, `guideChapterCreate`, `guideSectionCreate`, `guideItemCreate`), as the service account
`fgv-revival-migration` (`USER` and `SUPER_ADMIN` on `fgv-revival`), so no tool here knows Nyuppsättning's tables.
The guide's Word import in the server was dropped; this replaces it, with the same rules
(`fgv-revival-spec` `specs/003-m2-guide/contracts/import.md`) and a person reading the result before it is sent.

Archive this repo when the guide is in.

## Steps

```
propose [<file.docx>] [--force]   read the Word document          → work/guide.json
(by hand)                         read and correct the proposal
try                               check it against Nyuppsättning   → work/results/guide-dry-run.json
apply                             build the first draft            → work/results/guide.json
discard --confirm                 remove the draft, e.g. one an apply left half built
```

Then a super admin reads the draft under *Guide* in Nyuppsättning, adds the English text where wanted, and publishes
it. Versions are numbered by the application, so it becomes v1; its note can say it is the Word document's v5.

`apply` refuses while a guide is published or a draft exists, so it runs once. `propose` refuses to overwrite a
proposal unless given `--force`, since the proposal holds the corrections. `work/guide.json` is committed as reviewed;
`work/results/` is not.

## Reading the proposal

```json
{ "introduction": [ { "sv": "…", "en": null, "_skip": null, "_note": "On the title page? …" } ],
  "chapters": [ { "title": { "sv": "A. Först: …", "en": null },
                  "items": [ { "type": "TIP", "text": { "sv": "…", "en": null } } ],
                  "sections": [ { "title": { "sv": "…", "en": null }, "items": [ … ] } ] } ] }
```

- Text is Markdown: bold, italics and links are kept, and everything else is escaped to read as in Word.
- `type` is a guide item type id in Nyuppsättning: `TIP` ("Praktiska tips"), `REQUIREMENT` ("Krav"), `QUESTION`
  ("Att ta reda på"), `TEXT`, or a type a super admin has added. `try` lists the ones the server has.
- Chapter titles keep their letter (`A. …`), since the text refers to chapters by letter ("se kapitel B").
- `"_skip": true` leaves out an introduction paragraph, a section or an item. Keys starting with `_` are never sent.
- English (`en`) may be filled in here or later in the draft.

What v5 gives, and what to look at (`_warnings`):

- 10 chapters, 25 sections, 101 tips, 19 requirements and 28 text items, and 6 introduction paragraphs.
- The first two introduction paragraphs are the title page (title, and version with author and date): probably
  `_skip`.
- Four lists under labels the guide has no type for, "Om kalaset", "Checklista för mötet", "Swish" and "BankGiro":
  the label is a `TEXT` item and its list items are `TEXT` items. Retype them, or make the label bold.
- The timeline picture under B, *Tidslinjen*, is not migrated; the paragraph before it remains. Add it as a link
  in the draft if it should stay.
- Typos are migrated as written (e.g. "Om nni har höstföreställningar"); correct them here or in the draft.

## Running

Locally, against the local stack (`fgv-infra-deploy` and `fgv-revival-deploy`, or `fgv-revival-server`'s
`docker compose`), with the realm's `fgv-revival-migration` client:

```
./gradlew bootRun --args='propose'
KEYCLOAK_CLIENT_SECRET=… ./gradlew bootRun --args='try'
```

Against staging or production, build with `./gradlew bootJar`, fill in `bin/migrate.env` from
`bin/migrate.env.example` (the secret is `fgv-infra-deploy`'s `secrets/clients/fgv-revival-migration`), and run
`bin/migrate.sh try`, `bin/migrate.sh apply`, or `java -jar build/libs/fgv-revival-migration-1.0.0.jar` with the
same variables.

Against staging, where Cloudflare Access is in front of every hostname: run `bin/migrate.sh` on the staging server,
joined to the shared Docker network that `fgv-infra-deploy` and `fgv-revival-deploy` use:

```
DOCKER_NETWORK=fgv-staging bin/migrate.sh try
```

In `bin/migrate.env`, point the URLs at the containers, and use the staging client's secret:

```
KEYCLOAK_TOKEN_URL=http://keycloak-server:8080/auth/realms/fgv/protocol/openid-connect/token
REVIVAL_GRAPHQL_URL=http://revival-api:8080/api/graphql
```

Keycloak's hostname is fixed (`KC_HOSTNAME`), so a token fetched from inside the network carries the public issuer
that Nyuppsättning expects. The same works on production (`DOCKER_NETWORK=fgv-production`), though the public URLs
do too.

Nyuppsättning accepts tokens only from the clients in `API_SECURITY_AUTHORIZED_PARTIES`. For the run, set it to
`fgv-revival,fgv-revival-migration` in `fgv-revival-deploy`'s `.env` and `docker compose up -d` (*The guide* in its
README), and set it back afterwards.

The client is in `fgv-keycloak`'s `realm/fgv.json`, which Keycloak imports only into a new realm. In a realm that
already exists, import the client and its service account from that file in the admin console (*Realm settings →
Action → Partial import*, choosing the client `fgv-revival-migration`), then run `fgv-infra-deploy`'s
`bin/configure-keycloak.sh` to set its secret.

## Tests

`./gradlew test` reads v5 itself and expects the counts and warnings above.

## When the migration is done

Disable the client `fgv-revival-migration` in Keycloak: it is a super admin of Nyuppsättning. In the admin console
under *Clients → fgv-revival-migration*, turn *Enabled* off, or in `fgv-infra-deploy`:

```shell
. ./.env
kcadm() { docker compose exec -T keycloak-server /opt/keycloak/bin/kcadm.sh "$@"; }
kcadm config credentials --server http://localhost:8080/auth --realm master \
  --user "$KEYCLOAK_ADMIN" --password "$(cat secrets/KEYCLOAK_ADMIN_PASSWORD)"
id=$(kcadm get clients -r "$KEYCLOAK_REALM" -q clientId=fgv-revival-migration --fields id --format csv --noquotes | tr -d '\r')
kcadm update "clients/$id" -r "$KEYCLOAK_REALM" -s enabled=false
```

Remove `fgv-revival-migration` from `API_SECURITY_AUTHORIZED_PARTIES`, and its secret from `bin/migrate.env`.

## License

[Apache 2.0](LICENSE.txt).
