# Отчёт: фикс бесконечного окна «Terms of Service / Privacy Updates» в Bluecord + сборка APK

Автор пайплайна: meow, 2026-12-19.
Цель отчёта — чтобы любой мог повторить всё с нуля: найти причину, внести фикс,
пересобрать APK и закоммитить.

---

## 1. Суть бага

Bluecord (база — стоковый Discord Android **126.21 - Stable**, legacy-клиент) после серверного
обновления Discord показывает полноэкранное «Terms of Service and Privacy Updates» бесконечно:
нажатие «Continue to Discord» закрывает экран, но при следующем рендере он открывается снова.

### Как устроен гейт в 126.21 (проверено по smali)

* Сервер присылает `required_action` в READY и событии `USER_REQUIRED_ACTION_UPDATE`.
* `RequiredAction$Companion.fromApiString()` мапит строку в enum:
  `AGREEMENTS`, `TOS_UPDATE_ACKNOWLEDGMENT`, `REQUIRE_*`, `NONE` (неизвестное/null → `NONE`).
* `StoreNavigation$ActivityNavigationLifecycleCallbacks$tosNavHandler$1` при значении
  `AGREEMENTS`/`TOS_UPDATE_ACKNOWLEDGMENT` открывает `WidgetTos`.
* Кнопка принятия: `PATCH /users/@me/agreements` (fire-and-forget) → `activity.finish()`.
  Очистка флага приходит **только** событием `USER_REQUIRED_ACTION_UPDATE` от сервера.
  Навигационный обработчик срабатывает на каждом resume, поэтому пока флаг не очищен —
  экран переоткрывается бесконечно.

### Проверка сервера (неавторизованные пробы; 401 = маршрут жив, 405 = метод запрещён, 404 = нет)

| Запрос | Результат |
|---|---|
| `POST /api/v9/users/@me/agreements` | 405 |
| `PUT /api/v9/users/@me/agreements` | 405 |
| `GET /api/v9/users/@me/agreements` | 405 |
| `PATCH /api/v9/users/@me/agreements` | **401 — маршрут жив** (то же на v6…v10) |
| `POST /api/v9/users/@me/consent` | 401 (контроль) |

Текущий веб-клиент (бандл из репо `Discord-Datamining/Discord-Datamining`, файл `current.js`,
и HTML `discord.com/login` из Wayback: `GLOBAL_ENV.API_VERSION = 9`) делает
**тот же PATCH на v9** с телом `{terms:true, privacy:true}`. Значение `TOS_UPDATE_ACKNOWLEDGMENT`
из enum текущего клиента **удалено** (там `AGREEMENTS`, `REQUIRE_*`, `REQUIRE_SAFETY_FLOWS`).

Вывод: метод/эндпоинт/версия у легаси корректны, но событие очистки флага у старого клиента
не применяется/не приходит, а экран перезапускается навигатором → вечный цикл.

### Фикс (клиентский, интерфейс не меняется)

1. Оба варианта кнопки отправляют один PATCH со **всеми** полями:
   `{terms:true, privacy:true, acknowledgment:true}` — закрывает любые outstanding-соглашения
   одним запросом (в т.ч. вариант ack↔agree round-robin).
2. Оптимистичная локальная очистка `required_action` при нажатии кнопки — убивает
   и мгновенный ре-шоу (гонка resume), и цикл, даже если событие от сервера запаздывает/теряется.
   Если PATCH реально отклонён сервером — покажется тост об ошибке и экран вернётся при
   следующем READY (как раньше), т.е. поведение честное.

---

## 2. Окружение (Arch Linux, без root)

```bash
# JDK 17 (портативный)
mkdir -p ~/blucord-build/tools && cd ~/blucord-build/tools
curl -L -o jdk17.tar.gz "https://api.adoptium.net/v3/binary/latest/17/ga/linux/x64/jdk/hotspot/normal/eclipse"
tar xzf jdk17.tar.gz && rm jdk17.tar.gz
export JAVA_HOME=$PWD/jdk-17.0.21.1+2   # подставь свою версию
export PATH=$JAVA_HOME/bin:$PATH

# Gradle 8.7 (wrapper-jar в репо BluecordPatcher отсутствует)
cd ~/blucord-build/tools
curl -L -o gradle-8.7-bin.zip https://services.gradle.org/distributions/gradle-8.7-bin.zip
bsdtar xzf gradle-8.7-bin.zip && rm gradle-8.7-bin.zip

# Android SDK: только licenses + пустая структура, AGP сам докачает platform-34/build-tools 34.0.0
mkdir -p ~/blucord-build/android-sdk/licenses
printf '24333f8a63b6825ea9c5514f83c2829b004d1fee' > ~/blucord-build/android-sdk/licenses/android-sdk-license
```

## 3. Репозитории

```bash
git clone https://github.com/bluemods/Bluecord.git          # кодовая база (патч-оверлей + Java-часть)
git clone https://github.com/bluemods/BluecordPatcher.git   # сборочный инструмент
cd BluecordPatcher && ~/blucord-build/tools/gradle-8.7/bin/gradle jar --no-daemon
# => build/libs/BluecordPatcher.jar
```

Примечание: в `BluecordPatcher/build.gradle.kts` может стоять `kotlin { jvmToolchain(8) }` —
если нет JDK 8, удали этот блок (сборка нормально идёт на JDK 17).

## 4. Стоковый Discord 126.21

Первичный источник: `https://cdn.bluesmods.net/downloads/discord-stock-126021.apk`
(SHA-384 = `5c3ae81ea5bb9379ee5f0b484960d887518e7e87223a195a34f61fda6c170c794e8acdda10fd890755ca1474edab0d3d`,
но CDN рвёт соединения после ~16 КБ — если качается так же плохо, брать отсюда):

```bash
# Зеркало: archive.org, item "com.discord_126.21_-_stable-126021_minapi21..."
curl -L -o discord-stock-126021.apk "https://archive.org/download/com.discord_126.21_-_stable-126021_minapi21arm64-v8aarmeabiarmeabi-v7amipsmips64/com.discord_126.21_-_Stable-126021_minAPI21%28arm64-v8a%2Carmeabi%2Carmeabi-v7a%2Cmips%2Cmips64%2Cx86%2Cx86_64%29%28nodpi%29_apkmirror.com.apk"
# размер должен быть ровно 113688490 байт; SHA-384 у зеркала отличается от bluesmods
# (другая zip-раскладка, тот же контент — проверено сравнением CRC всех записей),
# патчер хэш не проверяет, если файл уже лежит на месте.
```

## 5. Ключ подписи и config.ini

```bash
cd ~/blucord-build
printf 'bluc0rd-l0cal-2026' > keystore.pass
$JAVA_HOME/bin/keytool -genkeypair -v -keystore bluecord.jks -storetype PKCS12 \
  -alias bluecord -keyalg RSA -keysize 3072 -validity 10950 \
  -storepass bluc0rd-l0cal-2026 \
  -dname "C=US, O=bluesmods.com, OU=Mobile Development, CN=Blue"

cat > config.ini <<EOF
[config]
BaseDir = $HOME/blucord-build/pd
BaseDecompiledApk = $HOME/blucord-build/decompiled

[gradle]
ProjectHome = $HOME/blucord
JavaHome = $JAVA_HOME

[sign]
SigningType = Password
KeyStoreFile = $HOME/blucord-build/bluecord.jks
KeyStorePassword = $HOME/blucord-build/keystore.pass
EOF

# ключ пароля читается как ФАЙЛ (KeyStorePassword = путь к файлу с паролем)
# Android SDK для gradle: в корне репо Bluecord создать local.properties:
echo "sdk.dir=$HOME/blucord-build/android-sdk" > ~/blucord/Bluecord/local.properties
```

ВАЖНО: APK, подписанный своим ключом, **не ставится поверх** официального Bluecord —
сначала удалить старый (сессия сбросится, нужен повторный логин). Все последующие
сборки подписывать ЭТИМ ЖЕ ключом, чтобы обновления ставились поверх.

## 6. Запуск сборки

```bash
cp discord-stock-126021.apk ~/blucord-build/pd/   # чтобы патчер не качал сам и не спрашивал y/n
cd ~/blucord-build
printf 'y\n' | java -Djava.io.tmpdir=$HOME/blucord-build/tmp \
  -jar BluecordPatcher/build/libs/BluecordPatcher.jar config.ini
```

Пайплайн: декомпиляция стока (legacy apktool 2.8.1) → gradle `:app:assembleDebug` →
декомпиляция результата → перенос `mods/kotlin/protobuf/webkit` smali в `smali_classes4`
→ инжекция `patch/` из репо → apktool b → zipalign → sign → `adb install` (упадёт без
устройства — это нормально, APK уже собран и подписан).

Результат: `~/blucord-build/pd/compiled-aligned.apk`.

### Известные грабли

* **На чистом клоне gradle падает**: `Unresolved reference: proto` — сгенерированные
  protobuf-классы не закоммичены, а патчер генерит их ПОСЛЕ gradle-сборки (баг их пайплайна).
  Воркараунд — сгенерировать вручную ДО сборки:
  ```bash
  mkdir -p ~/blucord/Bluecord/app/src/main/generated
  ~/blucord-build/pd/linux/protoc/bin/protoc \
    --proto_path=~/blucord/Bluecord/app/protos \
    --java_out=lite:~/blucord/Bluecord/app/src/main/generated \
    ~/blucord/Bluecord/app/protos/bluecord.proto
  chmod +x ~/blucord-build/pd/linux/protoc/bin/protoc   # если нужно
  ```
* Если что-то из битбакет-загрузок (smali/apktool jar) зависло — файлы кладутся в
  `~/blucord-build/pd/linux/`, можно докачать руками и повторить.
* `java: command not found` внутри патчера → убедись, что `java` в PATH у дочерних процессов.

---

## 7. САМ ФИКС (что коммитим в репо Bluecord)

Все правки — в **патч-оверлей** (`patch/`), механизм: injectPatch просто копирует файлы
поверх декомпилированного стока. Ни один из 4 файлов в оверлее ранее не присутствовал —
они добавляются целиком, копией из декомпила (`~/blucord-build/decompiled/`) с правками.

Шаг 0 — скопировать исходники:

```bash
cd <repo>/patch
mkdir -p smali/com/discord/widgets/tos
D=~/blucord-build/decompiled
cp "$D/smali/com/discord/restapi/RestAPIParams\$UserAgreements\$Companion.smali" smali/com/discord/restapi/
cp "$D/smali_classes2/com/discord/stores/StoreUserRequiredActions.smali" smali_classes2/com/discord/stores/
cp "$D/smali/com/discord/widgets/tos/WidgetTos\$configureCommonTosModalUI\$1.smali" smali/com/discord/widgets/tos/
cp "$D/smali/com/discord/widgets/tos/WidgetTos\$configureAgreementUI\$\$inlined\$with\$lambda\$1.smali" smali/com/discord/widgets/tos/
```

### 7.1 `patch/smali/com/discord/restapi/RestAPIParams$UserAgreements$Companion.smali`

Заменить тело `acknowledge()` и `agree()` — вместо выборочных полей слать все три TRUE
(маска `0x0` = использовать все переданные аргументы):

```smali
.method public final acknowledge()Lcom/discord/restapi/RestAPIParams$UserAgreements;
    .locals 7

    new-instance v6, Lcom/discord/restapi/RestAPIParams$UserAgreements;

    sget-object v1, Ljava/lang/Boolean;->TRUE:Ljava/lang/Boolean;

    sget-object v2, Ljava/lang/Boolean;->TRUE:Ljava/lang/Boolean;

    sget-object v3, Ljava/lang/Boolean;->TRUE:Ljava/lang/Boolean;

    const/4 v4, 0x0

    const/4 v5, 0x0

    move-object v0, v6

    invoke-direct/range {v0 .. v5}, Lcom/discord/restapi/RestAPIParams$UserAgreements;-><init>(Ljava/lang/Boolean;Ljava/lang/Boolean;Ljava/lang/Boolean;ILkotlin/jvm/internal/DefaultConstructorMarker;)V

    return-object v6
.end method
```

`agree()` — **идентично** (тот же новый список инструкций; было: agree() → `{terms,privacy}`
(маска `0x4`), acknowledge() → `{acknowledgment}` (маска `0x3`)).

### 7.2 `patch/smali_classes2/com/discord/stores/StoreUserRequiredActions.smali`

В конец файла (после `observeUserRequiredAction`) добавить публичный метод:

```smali
.method public final forceClearRequiredAction()V
    .locals 1

    sget-object v0, Lcom/discord/models/requiredaction/RequiredAction;->NONE:Lcom/discord/models/requiredaction/RequiredAction;

    iput-object v0, p0, Lcom/discord/stores/StoreUserRequiredActions;->userRequiredAction:Lcom/discord/models/requiredaction/RequiredAction;

    invoke-virtual {p0}, Lcom/discord/stores/StoreV2;->markChanged()V

    return-void
.end method
```

### 7.3 + 7.4 Оба обработчика кнопки принятия

`patch/smali/com/discord/widgets/tos/WidgetTos$configureCommonTosModalUI$1.smali` (вариант-ack)
и `patch/smali/com/discord/widgets/tos/WidgetTos$configureAgreementUI$$inlined$with$lambda$1.smali` (вариант-agree).

В `onClick(Landroid/view/View;)V` в ОБОИХ файлах: увеличить `.locals 4` → `.locals 6`
и сразу после `.locals` вставить:

```smali
    invoke-static {}, Lcom/discord/stores/StoreStream;->getUserRequiredActions()Lcom/discord/stores/StoreUserRequiredActions;

    move-result-object v4

    sget-object v5, Lcom/discord/models/requiredaction/RequiredAction;->NONE:Lcom/discord/models/requiredaction/RequiredAction;

    invoke-virtual {v4, v5}, Lcom/discord/stores/StoreUserRequiredActions;->forceClearRequiredAction()V
```

(инжекция стоит ПЕРЕД отправкой запроса: к моменту `finish()` → resume флаг уже NONE,
навигатор экран не переоткрывает; PATCH при этом всё равно уходит на сервер.)

Проверка синтаксиса перед сборкой:

```bash
mkdir -p /tmp/smali-check && cp <4 файла> /tmp/smali-check/
java -jar ~/blucord-build/tools/smali-2.5.2.jar a /tmp/smali-check -o /tmp/out.dex && echo OK
```

## 8. Пересборка и проверка результата

```bash
cd ~/blucord-build && printf 'y\n' | java -jar BluecordPatcher/build/libs/BluecordPatcher.jar config.ini
```

Проверить, что фикс внутри собранного APK (baksmali + grep):

```bash
# classes.dex: оба onClick содержат forceClearRequiredAction
# classes2.dex: StoreUserRequiredActions содержит forceClearRequiredAction
# classes.dex: RestAPIParams$UserAgreements$Companion: acknowledge/agree = 3x TRUE + маска 0
```

Подпись: `apksigner verify --print-certs compiled-aligned.apk` →
`DN: C=US, O=bluesmods.com, OU=Mobile Development, CN=Blue` (свой SHA-256).
versionCode/versionName остаются `126021 / "126.21 - Stable"` (как у официальных релизов Bluecord).

## 9. Коммит

```bash
cd ~/blucord/Bluecord
printf '\n# local build artifacts\n*.apk\n' >> .gitignore   # если .apk ещё не игнорируется
git add -A patch .gitignore gradlew
git commit -m "Fix infinite Terms of Service / Privacy Policy prompt loop

Discord's server now issues required_action = AGREEMENTS for the updated
Terms/Privacy consent. The legacy client PATCHed /users/@me/agreements
correctly, but the gateway USER_REQUIRED_ACTION_UPDATE that clears the
gate was not reflected client-side, so the screen re-appeared endlessly
after accepting.

- Send all agreement fields (terms, privacy, acknowledgment) in a single
  PATCH regardless of which gate variant is shown, so every outstanding
  agreement is recorded in one request.
- Clear the user required action store optimistically when the accept
  button is pressed (forceClearRequiredAction), which stops the
  immediate re-show race and the infinite loop even if the gateway
  update event is delayed.

No UI changes: the consent screen itself is untouched."
```

## 10. Проверка на устройстве

1. Удалить старый Bluecord, установить новый APK, залогиниться.
2. Экран соглашения появляется один раз, после «Continue to Discord» не возвращается
   (в т.ч. после переподключения/рестарта приложения — если PATCH принят сервером).
3. Интерфейс (сам экран, тексты, кнопки) — без изменений.
