# PR description (готовый текст для PR в bluemods/Bluecord)

> Файл НЕ входит в PR-ветку `fix/tos-loop` — только для удобства.
> Ветка: `fix/tos-loop` (2 коммита поверх upstream `master` = `94ea8fd`).

## Title

```
Fix infinite "Terms of Service and Privacy Updates" prompt loop
```

## Body (вставить в описание PR)

```markdown
## Problem
After Discord's server-side consent rollout, the full-screen
"Terms of Service and Privacy Updates" screen (`WidgetTos`) re-appears
endlessly: accepting it closes the screen, but it immediately opens again
(and keeps re-appearing on every app start).

## Root cause
Acceptance is a fire-and-forget `PATCH /users/@me/agreements` followed by
`Activity.finish()`. The gate is driven by `required_action`
(`AGREEMENTS` / `TOS_UPDATE_ACKNOWLEDGMENT`) from gateway READY and the
`USER_REQUIRED_ACTION_UPDATE` event (`StoreUserRequiredActions`).
The screen is only dismissed when that event clears the required action;
the navigation handler (`StoreNavigation$...$tosNavHandler$1`) re-opens
`WidgetTos` on every activity resume while the store still holds the
required action, so if the clear never happens the screen loops forever.

Verified against the live API (unauthenticated probes): `PATCH
/users/@me/agreements` is still routed (401 without auth) on v6-v10,
while `POST`/`PUT`/`GET` return 405. The current web client sends the
same `PATCH` on v9 with `{terms, privacy}` (checked via the current web
bundle), and its required-action enum no longer contains
`TOS_UPDATE_ACKNOWLEDGMENT` (only `AGREEMENTS`, `REQUIRE_*`,
`REQUIRE_SAFETY_FLOWS`). So the legacy request format is fine, but the
client-side store never gets cleared.

## Fix (no UI changes)
1. `RestAPIParams$UserAgreements$Companion` — both `agree()` and
   `acknowledge()` now send all agreement fields
   (`terms`, `privacy`, `acknowledgment`) in a single PATCH, so every
   outstanding agreement is recorded at once regardless of which gate
   variant the server requests (the old code sent subsets:
   `{terms, privacy}` / `{acknowledgment}`).
2. Both accept-button handlers
   (`WidgetTos$configureCommonTosModalUI$1`,
   `WidgetTos$configureAgreementUI$$inlined$with$lambda$1`) optimistically
   clear `StoreUserRequiredActions` via the new public
   `forceClearRequiredAction()` before dispatching the request. This stops
   the immediate re-show race (the screen used to be re-opened by the
   navigation handler while the gateway event was still in flight) and
   kills the infinite loop even if the gateway update event is delayed or
   lost. If the PATCH is actually rejected by the server, the existing
   error toast still shows and the gate returns on the next READY, i.e.
   behavior stays honest.

## Testing
- Built from source with BluecordPatcher (stock 126.21 + patch overlay).
- Verified the patched smali is present in the built APK
  (`classes.dex` / `classes2.dex`).
- Installed on a device: the consent screen appears once and does not
  come back after accepting (including app restarts).
- Smali changes were assembled with smali 2.5.2 without verifier issues.
```

## Как открыть PR

```bash
# 1) сделать форк bluemods/Bluecord на GitHub (кнопка Fork)
# 2) добавить remote и запушить ветку:
cd ~/blucord
git remote add fork https://github.com/<USERNAME>/Bluecord.git
git push -u fork fix/tos-loop
# 3) открыть PR: https://github.com/bluemods/Bluecord/compare/master...<USERNAME>:Bluecord:fix/tos-loop
```

Примечания:
- В ветке ТОЛЬКО фикс + .gitignore; `gradlew` chmod, отчёт и прочее локальное — не включены
  (для сборки на Linux другу понадобится `chmod +x gradlew` перед запуском патчера).
- Второй коммит (`.gitignore`) можно дропнуть, если мейнтейнер попросит минимальный дифф.
