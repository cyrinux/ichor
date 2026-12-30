# Google Play Console: listing and policy answers

Package `name.levis.ichor`. The store listing itself (texts in six languages, icon,
feature graphic, screenshots) lives in `fastlane/metadata/android/`, in the layout
`fastlane supply` and IzzyOnDroid read. Regenerate the graphics with `scripts/play-assets.sh`.

Paste-in values for the Console forms that fastlane cannot upload follow.

## The Play build

`./build.sh play` (or `just build-play`) builds `app/build/outputs/bundle/play/app-play.aab`:
the `play` build type, i.e. the release build with

- **no self-updater** (Play's Device and Network Abuse policy): `BuildConfig.SELF_UPDATE` is
  false, so there is no Settings → Updates section, no update banner and no daily check, and
  `src/play/AndroidManifest.xml` removes `REQUEST_INSTALL_PACKAGES` and the install receiver;
- **no donation links** (Payments policy: only charities may take donations outside Play
  Billing): `BuildConfig.DONATIONS` is false, so the support card, the Sponsors link and the
  crypto addresses are hidden. The website keeps them.
- **feature funding** instead (`BuildConfig.FEATURE_FUNDING`): Settings → About → *Fund
  features*, also offered by the occasional support card. See **Feature funding** below.
- **the paywall** (`BuildConfig.PAYWALL`): a free tier of one Talos and one Kubernetes cluster,
  and Ichor Pro for the rest. The open-source builds have no paywall: every feature, no limit.
  See **Free download, Ichor Pro and feature funding** below.

CI builds it on every push (artifact `android-play`, with its R8 mapping). On a `v*` tag,
`release.yml` runs the `android upload` lane of `fastlane/Fastfile`, once the `WIF_PROVIDER` and `SERVICE_ACCOUNT` secrets of the `release` environment
are set: the bundle, its mapping and release notes go to the **internal** track, rolled out
to testers, and the store listing (texts, icon, feature graphic, screenshots) is updated
from this directory. Images are only re-uploaded when they changed. Set the repository
variable `PLAY_RELEASE_STATUS=draft` to get a draft instead.

Release notes ("What's new") are `<locale>/changelogs/<versionCode>.txt`. `just release-tag`
drafts the en-US file from the `feat`/`fix`/`perf` commits since the previous tag
(`scripts/play-notes.py`), opens it in `$EDITOR` and commits it before tagging (only
en-US: other locales are not generated). Empty the draft, or tag without
a terminal, and CI generates the en-US notes on the tag instead. Play's limit is 500
characters per language.

## One-time setup

1. **Create the app** in the Play Console (App name `Ichor for Kubernetes & Talos`, App). It was
   created Paid; since the switch it is Free, with Ichor Pro as in-app products (see
   **Switching from paid to free**). Fill in the forms below.
2. **Play App Signing: choose "Use existing app signing key"** and upload the release key
   (Play's PEPK tool encrypts it). Play installs and GitHub/Obtainium installs then share one
   signature, so a user can move between them without uninstalling. With a Play-generated
   key, they could not. The same key also serves as the upload key, which the CI already
   signs with.
3. **Upload the first AAB by hand** (`android-play` artifact of the tag's run, or
   `ICHOR_KEYSTORE=… just build-play`): the API cannot create the first release.
4. **Service account for CI uploads (Workload Identity Federation, no JSON key):** Google
   Cloud → enable the *Google Play Android Developer API*, create a service account, a
   workload identity pool with a GitHub OIDC provider restricted to this repository
   (`assertion.repository == 'cyrinux/ichor'`), and grant the repository's principal
   *Workload Identity User* on the service account. Play Console → Users and permissions →
   invite the service account's email with *Release to testing tracks* and *Manage store
   presence* (listing and screenshots) for this app. Then:
   `gh secret set WIF_PROVIDER --env release --body projects/<number>/locations/global/workloadIdentityPools/<pool>/providers/<provider>`
   and `gh secret set SERVICE_ACCOUNT --env release --body <name>@<project>.iam.gserviceaccount.com`.
5. **Closed test** (new personal developer accounts): at least 12 testers opted in for 14
   days in a row before production access can be requested. Done: Ichor is in production
   since December 2026.
6. **Reviewer access:** the app does nothing without a talosconfig, and reviewers reject apps
   they cannot get into. See **App access** below.

## Free download, Ichor Pro and feature funding (in-app products)

The Play build is a **free download** (Store settings → Free or paid: Free). Play users fund the
project through **Ichor Pro**, while the open-source builds from the repository and GitHub
releases stay free with every feature and no limit. `docs/terms.html` describes both, and
`docs/pricing.html` (the website's pricing page) is what users read: keep both in step with the
code and with `fastlane/play-products.json`.

- **Free tier:** one Talos cluster and one Kubernetes cluster. A Talos cluster with its own
  kubeconfig counts as one; demo clusters never count. Viewing, logs, events, shells, alerts,
  node operations, upgrades, the machine config try mode, import and the demo are free.
- **Ichor Pro** unlocks unlimited clusters; the all-clusters view, cross-cluster search and
  insights; AI diagnosis and the on-device model; runbooks and the audit log; Git repository
  and GitOps editing; network capture; Talos virtual machines (open on the demo cluster); the
  Midnight and Gold app icons; acknowledging a repeating critical alert from Wear OS. No running cost: AI uses the user's own key or the
  model on the phone, and nothing runs on a server.
- **Ways to get it:** `pro_lifetime`, a one-time *non-consumable* product (€19.99), or the
  `plus` subscription (€1.49 a month, €9.99 a year), which unlocks the same Pro. **Cluster
  packs** `clusters_3_a`, `_b`, `_c`: three identical non-consumables (€4.99, +3 clusters each),
  because Play lets an account own a non-consumable once; the app sells the next one not yet
  owned. Prices are in EUR in the file; Play converts them per country.
- **Clusters over the allowance** are never deleted: they stay listed with a lock until the
  user unlocks them or removes one, and background checks, widgets and the all-clusters view
  skip them.
- **Early buyers:** an install made before `FREE_SWITCH_AT` (`data/LegacyAccess.kt`; Play keeps
  `firstInstallTime` across updates) was a purchase, so it gets Pro for life. A flag in the
  `ichor-legacy` prefs file remembers it and is the only file the Play build backs up.
  `FREE_SWITCH_AT` is 2026-12-28 00:00 UTC. Anyone missed emails `ichorformobile@proton.me` (the
  address the app's Pro screen links to) and gets a promo code (see **Switching from paid to
  free**, step 6).
- **Checking purchases:** on the phone, with Play Billing, on every resume; no server, no
  account. Every purchase is acknowledged at once and again on the next resume if that failed
  (Play refunds a purchase left unacknowledged for 3 days). When Play answers, the owned set
  is replaced, so a refund removes Pro; when Play cannot be asked, the last answer holds.
  `ITEM_ALREADY_OWNED` refreshes, which also restores.
- **Fixed (#1093): euro prices included VAT twice over.** The first products created on
  2026-12-27 took the file price as tax-exclusive, so euro countries got VAT on top
  (`pro_lifetime` €23.99 in France instead of €19.99). The file prices now include tax
  (`prices_include_tax`); `-f reprice=true` brings existing products to them.
- **The Pro trial:** a new install gets 7 days of Pro from its first real cluster (the Plus
  perks excepted), then the free tier; nothing is charged, so nothing to set up in the Console.
  After the trial the free tier is watch-only: shells, node operations and upgrades are Pro.
  Installs from before the trial keep them free.
- **The reminder:** on the Play build, a dismissible card every 10 opens, never in the first 3
  days, gone once the user has Pro. No fake urgency; "Not now" snoozes it for 10 more opens.

On top of that, users can tip the project or back the features they want next with Play in-app
purchases; neither unlocks anything. There is no server: the list comes from
`docs/roadmap.json` on the website, and what each feature raised comes from the Play Console
reports.

- **Products:** one-time, *consumable* products (the app consumes each purchase at once, so
  it can be bought again and is acknowledged in time). Only ids starting with `tip_` or `fund_`
  are ever consumed: `pro_lifetime` and the packs are not. Every id `docs/roadmap.json` lists is
  in `fastlane/play-products.json`, and the products lane creates it (see **Products from the
  repository** below). An id missing in the Console, or inactive, simply shows no button. Ids
  used now:
  `tip_2`, `tip_5`, `tip_10`, and `fund_<feature>_2`, `_5`, `_10` per feature (open now:
  `fund_relay_*`, `fund_plugins_*`).
  Name a product after its feature ("Act on data services: €5"), as Play shows that name on
  the payment sheet and the receipt.
- **Adding a feature:** add its three products to `fastlane/play-products.json` and create them
  with the products lane (`just play-products-check` fails until the file has every id the
  roadmap offers), add an entry to `docs/roadmap.json` (title and
  description per language, `goal` in whole `currency` units, `status` `open`,
  `in_progress` or `shipped` with `shippedIn`, optional https `issue` link) and push: the
  website deploys it and the app picks it up the next time the screen opens.
  `RoadmapTest.publishedRoadmapIsValid` fails if an entry would be dropped.
- **Progress bars:** update `raised` by hand from Download reports → Financial → Estimated
  sales (or Earnings), summed per product id, net of refunds.
- **Wording:** the screen says backing supports development and buys neither the feature nor
  a delivery date. Keep descriptions to what is planned; don't promise dates.
- **Testing:** add testers under Settings → License testing; their purchases are free and
  are refunded automatically. Purchases only work in a build installed from Play (any track).

## Ichor Plus (subscription)

**Ichor Plus** is the subscription form of Ichor Pro on the Play build (the Pro screen, Settings
→ About). It unlocks exactly what `pro_lifetime` does, read on the phone from what Play answers:
there is no server and no purchase verification. The open-source builds have no Plus screen and
need none.

- **Product:** the subscription `plus`, with two auto-renewing base plans, `monthly` (billing
  period 1 month) and `yearly` (1 year), is in `fastlane/play-products.json`; the products
  lane creates it and, with `activate`, activates the base plans. The app shows one button per
  active base plan, cheapest first; offers (free trials, intro prices) are not shown yet.
- **Missing or inactive:** while `plus` has no active base plan, the screen says "Ichor Plus is
  not on sale yet" and shows no button, so the app can ship before the product exists.
- **Acknowledging:** the app acknowledges a new subscription at once, and again on the next
  resume if that failed (Play refunds a purchase left unacknowledged for 3 days).
- **Entitlement:** checked on every app resume. A cancelled subscription stays on until its
  paid period ends (Play still returns it, also during a grace period). When Play cannot be
  asked, the last "subscribed" answer holds for 3 days.
- **Perks** (now part of Pro, bought once or through Plus): the Midnight and Gold launcher icons (Settings → Appearance → App icon; the
  other backgrounds of the same artwork are free in every build, the black default is the Play
  build's and the open-source builds, green by default, offer neither Midnight nor Gold) and a "Plus" badge beside the version in
  About. No running cost. Each icon is an `activity-alias` of `MainActivity` (exactly one
  enabled). The switch happens when the app goes to the background (disabling the alias the
  app runs from would close it), and the launcher shortcuts are published again on the new
  alias. Once the subscription has ended, the next time the app goes to the background brings
  the default icon back if one of those two was chosen.
  The release that moved the launcher entry to an alias made an existing home-screen shortcut
  of the app disappear once, on every build: add the icon again from the app drawer.
  Second perk: the Wear OS app lists the critical alerts the phone posts again until
  acknowledged, each with Acknowledge (a Data Layer message to the phone's `WearAckService`,
  which checks Pro and that the alert still repeats). No running cost: nothing
  leaves the phone and the watch, and nothing is sent to the cluster.
- **Managing:** the screen links subscribers to
  `https://play.google.com/store/account/subscriptions?sku=plus&package=name.levis.ichor`.
- **Testing:** license testers (Settings → License testing) subscribe for free, on Play's
  accelerated renewal periods (a month lasts minutes). Purchases only work in a build installed
  from Play (any track).

## Products from the repository

The one-time products and the subscription are a file, `fastlane/play-products.json`, and the
`android products` lane (`fastlane/Fastfile`, logic in `fastlane/lib/play_products.rb`) applies
it through the Google Play Developer API. fastlane's `supply` has no action for products; the
lane uses the same credentials.

- **The file:** `one_time` (id, `price` `{currency, amount}`, `name` and `description` per
  locale) and `subscriptions` (id, `title`, `benefits` and `description` per locale, and
  `base_plans` with an id, a `period` such as `P1M`, and a price). Locales are those of
  `fastlane/metadata/android/`; `en-US` is required. A one-time product goes through the
  one-time products API (`monetization.onetimeproducts`; the legacy `inappproducts` API is not
  used) as one legacy-compatible buy option. `"placeholder": true` marks a price nobody has set
  yet: the lane refuses to apply the file until it is set.
- **Prices include VAT:** a price in the file, one-time or base plan, is what the buyer pays,
  VAT included. Every region priced in the file's currency (all eurozone countries for EUR)
  pays exactly that amount, €19.99 in France as in Germany, and the developer absorbs the VAT
  differences between countries. Play's `pricing:convertRegionPrices` treats its input as
  tax-exclusive, so the lane does not convert the file price itself: it converts the pre-tax
  equivalent, price / (1 + `prices_include_tax`), the reference VAT rate at the top of
  `fastlane/play-products.json` (0.20: €19.99 → €16.66 converted), and every other region gets
  Play's conversion of that, with its local pricing patterns. The new-regions price
  (`newRegionsConfig`, a base plan's `otherRegionsConfig`) is the file price in EUR and the
  converted price in USD; the EUR one is the reference price the diff compares the file
  against. For a product with no new-regions price (one made with the legacy API, say), the
  lane reads the price of a region priced in the file's currency.
- **Checked offline:** `just play-products-check` (also in `./build.sh check`): ids unique and
  valid, prices well formed, Play's length limits, known locales, and every product id of
  `docs/roadmap.json` present. `just play-products-test` runs the lane's logic against a fake
  API (CI's "Fastlane lanes" job).
- **The workflow:** Actions → *Play products* (`.github/workflows/play-products.yml`), with the
  `release` environment's Workload Identity Federation. Its default run prints one line per
  product, `create`, `update` with every field that differs, or `unchanged`, and writes
  nothing:

  ```sh
  gh workflow run play-products.yml                                  # the diff only
  gh workflow run play-products.yml -f apply=true                    # create and update
  gh workflow run play-products.yml -f apply=true -f activate=true   # and activate new ones
  ```

  Locally: `SUPPLY_JSON_KEY=<key file> just play-products` (`apply:true`, `activate:true`,
  `reprice:true`).
- **Repricing (`reprice`):** off by default. Without it the diff counts the regions whose
  Console price differs from the computed one and changes nothing. With it the diff prints one
  line per region, `<product> FR: EUR 23.99 → EUR 19.99`, and with `apply` the lane updates the
  regional and new-regions prices of existing one-time products and base plans. A base plan's
  new price applies to new subscribers only: Play keeps existing subscribers in their legacy
  price cohort, and the lane never migrates them (`basePlans.migratePrices` is not called).
  Review the diff first:

  ```sh
  gh workflow run play-products.yml -f reprice=true                  # every region, old → new
  gh workflow run play-products.yml -f apply=true -f reprice=true    # update them
  ```
- **Activating:** `activate` activates the products and base plans the run creates, and the
  purchase options and base plans still in draft. A product or base plan someone deactivated
  in the Console stays inactive; the lane only reports it.
- **What it never does:** delete or deactivate a product or a base plan (a subscription id or a
  base plan id can never be reused once created, so check the diff before `apply`), change
  the price of a product that exists without `reprice` (it prints the old and new price
  instead), or move existing subscribers to a new price.
- **Still by hand:** the payments profile and tax forms, license testers (Settings → License
  testing), and the service account's permission: invite it with the Console permission that
  covers in-app products and subscriptions for this app, on top of the release permissions in
  **One-time setup**. Until then Play answers 403 and the workflow fails before printing a diff.

## Switching from paid to free

**Done on 2026-12-27.** The Play build switched from a paid download to free + Ichor Pro on
27 December 2026, a week earlier than the planned 3 January 2027. The code ships in the switch
release (`PAYWALL` true in the `play` build type, `FREE_SWITCH_AT` set to
2026-12-28 00:00 UTC in `data/LegacyAccess.kt`), so installs from before 28 December 2026 get
Pro for life; this page, the website and the listing went with it. The steps, kept for the
record:

1. **Products.** `gh workflow run play-products.yml` and read the diff: `pro_lifetime` and
   `clusters_3_a/_b/_c` as `create`, the `plus` base plans at €1.49 and €9.99. Then
   `gh workflow run play-products.yml -f apply=true -f activate=true`. A 403 means the service
   account lacks the in-app products permission (see **Products from the repository**).
2. **License testers.** Settings → License testing: add the testers' Google accounts. On a
   build installed from Play, buy each product, refund it in the Console and check Pro or the
   pack goes away on the next resume; a slow test card leaves the purchase pending (not owned).
3. **Release.** Tag the switch release: CI puts it on the internal track. Test it there (an
   install from before `FREE_SWITCH_AT` shows "early buyer"; a fresh install gets the free
   tier), then promote to production at 100%: `gh workflow run play-production.yml -f tag=<tag>`.
4. **Price. Done:** Monetize → App pricing → **Free** was clicked on 2026-12-27, before
   `FREE_SWITCH_AT` (2026-12-28 00:00 UTC). It cannot be
   undone: Play never lets a free app become paid again. Flipping a little early is harmless
   (the few free installs before the date also get Pro for life); flipping late wrongs real
   buyers, whose paid installs after the date would not be recognized.
5. **Listing.** The store texts (free, with optional Pro; no prices, Play shows them) go up
   with the next release's `supply` upload; nothing to do by hand.
6. **Early buyers who write in.** Anyone whose purchase the app missed emails
   `ichorformobile@proton.me`. Monetize → Promo codes: create codes for `pro_lifetime` and reply with
   one.

## Main store listing

| Field | Value |
|---|---|
| App name | `Ichor for Kubernetes & Talos` (`<locale>/title.txt`) |
| Short / full description | `fastlane/metadata/android/<locale>/` |
| App icon | `images/icon.png` (512×512) |
| Feature graphic | `images/featureGraphic.png` (1024×500) |
| Phone screenshots | `<locale>/images/phoneScreenshots/` (7 per locale, 1080×2082 PNG) |
| 7" tablet screenshots | `en-US/images/sevenInchScreenshots/` (7, portrait, from the `Nexus 7 2013` emulator profile, 600 dp wide) |
| 10" tablet screenshots | `en-US/images/tenInchScreenshots/` (7, landscape, from the `pixel_tablet` emulator profile, 1280 dp wide) |
| Wear OS screenshots | none yet: hand step. Play reviews a Wear app with an activity for Wear quality (round screens, no phone-only UI) and wants at least one Wear screenshot (384×384 or larger, square) under *Store presence → Main store listing → Wear OS*; take it on a round Wear emulator |
| Default language | English (United States), en-US |
| Translations | fr-FR, es-ES, uk, de-DE, it-IT, zh-CN, ru-RU, pt-BR, ja-JP |

The screenshots (ratio 1.93, under Play's 2:1 limit, and at least 1080 px wide) qualify for
featuring and recommendations. Their `N_` prefix sets the order `fastlane supply` uploads
them in. To retake every locale: `just store-screenshots` on an emulator, or the Screenshots
workflow with its `store` input and its `store-screenshots` artifact, then
`scripts/play-assets.sh`. The icon and feature graphic exist in en-US only, and Play uses them
for the other locales. The tablet sets are en-US only too, so the tablet layouts (two-column
overview, rail, nodes and apps beside their list) show in the listing. To retake them: the
Screenshots workflow with its `tablets` input, then unzip the `tablet-screenshots-7in` and
`tablet-screenshots-10in` artifacts at the root; or locally `just store-screenshots --size 7in`
(or `10in`) on a tablet emulator of that profile. Each set is written whole or not at all.

## Store settings

| Field | Value |
|---|---|
| App or game | App |
| Free or paid | Free — Ichor Pro, Ichor Plus and the cluster packs are in-app products (see **Free download, Ichor Pro and feature funding**). Paid → free cannot be undone. The ToS (see **Terms of service** below) describes both kinds of build |
| Category | Tools |
| Tags | Developer tools, Monitoring, Network tools (pick the closest offered) |
| Contact email | required, shown publicly: use a project address rather than a personal one |
| Website | `https://cyrinux.github.io/ichor/` |
| Privacy policy | `https://cyrinux.github.io/ichor/privacy.html` |

## App content

Left menu: **Monitor and improve → Policy and programs → App content** (older Console
layouts: **Policy → App content**). The Console's search bar also finds it: type "App content".

### Privacy policy

`https://cyrinux.github.io/ichor/privacy.html` (from `docs/privacy.html`, published
with the GitHub Pages site).

### Terms of service

`https://cyrinux.github.io/ichor/terms.html` (from `docs/terms.html`, published with the
GitHub Pages site, translated into the nine site languages). Play requires the app-level
declaration to match what the store listing claims: it explains the free open-source builds
with donations, and the free Play download with Ichor Pro, Ichor Plus, cluster packs, tips and
feature funding, and Pro for life for early buyers. The pricing page
(`https://cyrinux.github.io/ichor/pricing.html`, from `docs/pricing.html`) lists what Pro
unlocks and the prices.

### Ads

No, the app does not contain ads.

### App access

"All or some functionality is restricted." The app only works against a Talos Linux cluster,
through a talosconfig (mTLS client certificate). There is no username or password.

Options, best first:

1. **A read-only talosconfig for a reachable demo cluster.** Give it as a QR code image URL
   and paste-able YAML in the instructions. Generate it with
   `talosctl config new talosconfig-review --roles os:reader --crt-ttl 2160h` and revoke it
   (let it expire, or rotate) after review.
2. **A built-in demo mode** that serves recorded data, which Play reviewers can open without
   a cluster. It also helps first-time users.

Instructions text (for option 1):

> Ichor is a client for Talos Linux server clusters and has no account. To review
> it: open the app, choose "Paste", paste the configuration from <URL>, and tap Import.
> Alternatively scan the QR code at <URL>. The configuration is read-only (os:reader) and
> connects to a demonstration cluster; reboot, shutdown and other operator actions are
> hidden for this role by design.

### Content rating (IARC questionnaire)

- Category: **All other app types** (utility, productivity, communication…).
- Violence, sexuality, language, controlled substances, gambling: **No** to all.
- Does the app allow users to interact or exchange content? **No.** Sharing a report through
  the system share sheet is not in-app user interaction.
- Does the app share the user's current location? **No.**
- Does the app allow purchases of digital goods? **Yes** (Ichor Pro, Ichor Plus, cluster packs,
  tips and feature funding, all through Play Billing).
- Is the app a web browser or search engine? **No.**

Expected rating: Everyone / PEGI 3 / USK 0.

### Target audience and content

- Target age groups: **18 and over** (a server administration tool). Not appealing to
  children.

### News app

No.

### Health apps, financial features, government apps

None of them.

### Data safety

Basis: the app has no backend. Cluster data goes straight to the user's own cluster. The AI
report goes to a provider the user picked, with their own key, only when they tap Ask. There
is no silent transfer: no SDK in the app sends anything on its own. QR codes are decoded on
the phone by ZXing (open source), which has no network code.

History: until v1.34 the QR scanner was Google ML Kit, whose diagnostics (device model, OS,
package and version, a per-install identifier, performance data) had to be declared. ML Kit
was removed in v1.35.0 (PR #491). The Play Console form was resubmitted with the answers
below on <date: fill in when resubmitted>.

**Data collection and security**

| Question | Answer |
|---|---|
| Does your app collect or share any of the required user data types? | **No** |

With "No", Play skips the encryption and deletion questions and the data types: nothing is
collected or shared in Play's sense (the borderline cases below explain why).

Every data type: **not collected**. Reasoning for the borderline cases:

- **Talosconfig, cluster state, logs** go only to servers the user owns and configured, not
  to the developer or a third party. They are not collected in Play's sense.
- **AI model on the phone** (provider "This phone"): nothing is sent; the report is read on the
  phone. Downloading a model fetches a public file from Hugging Face on the user's tap; no user
  data goes with it. Nothing to declare.
- **AI diagnosis**: transferred to a third party only on a specific user action (tapping Ask,
  after seeing the report), with a provider and key the user entered. Play exempts
  user-initiated transfers the user reasonably expects from the "shared" disclosure. The
  report is cluster telemetry, not one of Play's personal data types. If a reviewer pushes
  back, declare **App activity → Other user-generated content**, shared, optional, purpose
  App functionality.
- **Camera**: frames are decoded on the device and never leave it, so photos and videos are
  not collected.
- **Purchases** (Ichor Pro, Ichor Plus, cluster packs, tips, feature funding): Google Play
  processes the payment; the app sends no purchase data to the developer or anyone else, and
  keeps the ids of the products bought only on the phone, so
  **Financial info → Purchase history** is left undeclared: the purchase data is Google
  Play's, not the app's. Check this against the Console's current help text when filling the
  form; if it asks otherwise, declare Purchase history as collected, not shared, required for
  App functionality.
- **Early-buyer flag**: one boolean (`ichor-legacy` prefs) goes into Android Auto Backup in the
  Play build, so Pro survives a new phone. It is in the user's own Google backup, not sent to
  the developer, and is not one of Play's data types: nothing to declare.
- **GitHub requests** (Talos release list, release notes, the funding list) send no user data; the IP address
  seen by any server is not declared as collection unless it is retained for the app's
  purposes.

### Permissions declarations

| Permission | Declaration needed | Note |
|---|---|---|
| `INTERNET`, `POST_NOTIFICATIONS` | No | |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` | **Yes**, see [Foreground services](#foreground-services) | open debug shells |
| `CAMERA` | No form; covered by the privacy policy | QR code import |
| `RUN_USER_INITIATED_JOBS` | No foreground service declaration: it is not one | the on-device model download (Android 14+), a user-initiated data transfer job; recheck if the Console asks |
| `REQUEST_INSTALL_PACKAGES` | No | removed from the Play build |
| `<queries>` for `io.kubenav.kubenav` | No | a single named package, not `QUERY_ALL_PACKAGES` |

### Foreground services

One of the app's own: `DebugShellService` (type **`specialUse`**), which keeps the debug shells
the user opened running after they leave the shell screen or the app. It runs only while a
shell runs, and shows one notification per shell (tap to go back to it, **Exit** to end it).
It is not `dataSync`: since Android 15 the system stops that type after about 6 hours a day, and
a terminal moves no data in the background. No other type fits a remote terminal.

WorkManager also merges `FOREGROUND_SERVICE` and its `SystemForegroundService`, without a
`foregroundServiceType`; the background checks never run in the foreground, so it needs no
declaration of its own.

The on-device model download is not a foreground service either: a user-initiated data transfer
job (Android 14+). v1.47.0 used WorkManager's foreground service with `dataSync` for it, and
Play refused the upload until the foreground service declaration covered `dataSync`.

**To do in the Console before the first release with it** (Play rejects or blocks the release
without it):

1. Upload a bundle with the service first: the declaration only appears once a bundle declaring
   `FOREGROUND_SERVICE_SPECIAL_USE` is on a track. The next tag does it (CI rolls out on the
   internal track); by hand, `just build-play` then the upload under [Release](#release).
2. **Monitor and improve → Policy and programs → App content**, then in the declarations
   list, **Foreground service permissions → Start** (or **Manage**). Not listed yet: it is
   still processing the upload, or the bundle lacks the permission (check the merged manifest
   with `aapt dump permissions` or the Console's **App bundle explorer**). Any pending
   declaration also shows under **Inbox** and on the release's review screen.
3. Tick **Special use** only. Leave every other type unticked.
4. **Description** of the feature (what the user does, and why it must keep running):

   > Ichor manages Talos Linux clusters. An administrator can open a debug shell: an
   > interactive terminal in a privileged container on one of their own nodes, started only by
   > an explicit tap (and a fingerprint/PIN when the app lock is on). The foreground service
   > keeps that terminal session open while the user switches to another screen or app, for
   > example to copy a command or check documentation, so the command running in it is not
   > killed. It runs only while at least one shell is open, shows one notification per shell
   > with an Exit button, and stops as soon as the user exits the last shell (from the app or
   > the notification) or the shell ends. No data is synced, uploaded or downloaded in the
   > background.

5. **Impact if deferred or interrupted**: *the user's terminal session on the node is cut, and
   whatever command they were running in it (a packet capture, a long diagnostic) is killed;
   they must start a new privileged container.*
6. **Video**: a short screen recording on a real (test) cluster, as the demo has no debug
   shell, with screenshot mode on (Settings → Privacy) to mask names, showing: node → **Debug shell** → **Start shell** → a command running → back
   button → the notification "Debug shell on <node>" stays → tap it, back in the same
   terminal → **Exit** on the notification → notification gone. Upload it as unlisted on
   YouTube (or Drive with link sharing) and paste the link.
7. **Save → Send for review**. The Console blocks the release until this is filled.

**In `AndroidManifest.xml`** the subtype the declaration matches is the
`PROPERTY_SPECIAL_USE_FGS_SUBTYPE` property of `DebugShellService`: keep both texts saying the
same thing.

**Data safety**: unchanged. The shell talks only to the user's own node.

## Release

- Release name: `0.6.0`, versionCode `56` (the commit count at the tag; `scripts/version.sh`).
- Release notes: `fastlane/metadata/android/<locale>/changelogs/56.txt`. For each later
  release, add `<versionCode>.txt` per locale (500 characters max); CI falls back to
  `default.txt` and uploads none for a locale that has neither.
- Every tag: CI rolls the bundle out on the internal track and updates the listing; promote
  it to production in the Console. By hand, the same upload is the lane CI
  runs (the package comes from `fastlane/Appfile`, the key file's path from `SUPPLY_JSON_KEY`):

```sh
SUPPLY_JSON_KEY=play-service-account.json fastlane android upload \
  aab:app/build/outputs/bundle/play/app-play.aab
```

  `fastlane android validate` takes the same options and only asks Play to check the upload:
  nothing is published. Options: `aab` (required), `mapping`, `track` (`internal`),
  `release_status` (`completed`). `just play-lanes` checks the Fastfile without credentials.

### Production

`.github/workflows/play-production.yml` promotes a tag's internal release to production;
nothing is rebuilt. Run it by hand:

```sh
gh workflow run play-production.yml -f tag=v1.76.0                 # every user
gh workflow run play-production.yml -f tag=v1.77.0 -f rollout=0.2   # staged rollout, 20%
gh workflow run play-production.yml -f tag=v1.77.0 -f rollout=1     # finish it
```

- The tag must still be the internal track's release, so promote the latest tag (or one
  that no newer tag has replaced on internal yet).
- Production release notes: `fastlane/production-notes/<locale>/<versionCode>.txt`
  (versionCode = `git rev-list --count <tag>`, 500 characters max). Without one, the
  internal notes in `metadata/android/<locale>/changelogs/` are used.
- The release name is the one Play gave the internal release, `<versionCode> (<version>)`.
- The service account needs *Release to production, exclude devices, and use Play App
  Signing* for this app, on top of the testing-track permissions above.
- The workflow runs the `android promote` lane (`fastlane/Fastfile`, options in
  `fastlane/lib/play_promote.rb`). By hand, with the key file in `SUPPLY_JSON_KEY` and the
  release notes already in place:
  `fastlane android promote version_code:1234 rollout:0.2`. A versionCode already in
  production only gets its rollout changed.
