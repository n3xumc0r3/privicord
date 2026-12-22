# Privicord

Форк **Bluecord 2.7.4** (фикс TOS-цикла включён) с собственным пакетом и
встроенным шифрованием сообщений в формате **age**. Подписан своим ключом
и **не конфликтует** с уже установленным Bluecord — они живут рядом как
два разных приложения.

## Установка рядом с Bluecord

| | Официальный Bluecord | Privicord |
|---|---|---|
| Package | `com.bluecord` | `com.privicord` |
| versionCode / versionName | 126021 / `126.21 - Stable` | 126023 / `126.21 - Privicord 1.0` |
| Провайдеры / permission | `com.bluecord.*` | `com.privicord.*` |
| Подпись | ключ bluesmods | локальный ключ (`~/blucord-build/bluecord.jks`) |
| Иконка | кот Bluecord | чёрный фон + белое лицо Discord |

Android считает это двумя независимыми приложениями: установка Privicord
не требует удаления Bluecord, сессии раздельные.

## Age-шифрование (E2EE для текста)

Реализация формата [age](https://age-encryption.org/v1) (X25519 +
ChaCha20-Poly1305 + HKDF-SHA-256 + Bech32), чистый Kotlin без внешних
зависимостей — `app/src/main/java/mods/crypto/age/`. Интероп с официальным
Go-клиентом `age` v1.2.1 проверен двусторонне (включая 200 КБ файлы).

- Настройка: `Настройки → Mods → Privicord Encryption → My Age Identity →
  Generate`; публичный ключ `age1...` отправляете собеседнику, его ключ
  добавляете в Contacts.
- **Зашифровать**: удержать сообщение → **Copy Encrypted** → контакт →
  вставить блок в чат.
- **Расшифровать**: удержать сообщение с блоком
  `-----BEGIN AGE ENCRYPTED FILE-----` → **Decrypt**.
- Произвольный текст: `Encrypt / Decrypt Text Tool`.
- Полная совместимость с CLI: `age -r` / `age -d` работает с тем, что
  шифрует Privicord, и наоборот.

## Сборка

Инструменты: `~/blucord-build` (JDK 17, Gradle 8.7, Android SDK,
apktool **2.11.1** — 2.8.1 падает на pinned-ресурсах `public.xml`).

```bash
cd ~/blucord
# 1. компиляция mods
JAVA_HOME=~/blucord-build/tools/jdk-17.0.21.1+2 \
  ~/blucord-build/tools/gradle-8.7/bin/gradle :app:assembleDebug --no-daemon

# 2. перенос mods/** в дерево
java -jar ~/blucord-build/tools/apktool_2.8.1.jar d -f \
  -o /tmp/meocord-gradle-d app/build/outputs/apk/debug/app-debug.apk
TREE=~/blucord-build/decompiled
rm -rf $TREE/smali_classes4/mods && mkdir -p $TREE/smali_classes4/mods
for d in /tmp/meocord-gradle-d/smali*/mods; do cp -r $d/. $TREE/smali_classes4/mods/; done

# 3. оверлей patch/
cp patch/AndroidManifest.xml patch/apktool.yml $TREE/
cp -r patch/res/. $TREE/res/
for d in patch/smali*; do cp -r $d/. $TREE/$(basename $d)/; done

# 4. сборка, выравнивание, подпись
java -jar ~/blucord-build/tools/apktool_2.11.1.jar b $TREE -o pd/privicord-unsigned.apk
BT=~/blucord-build/android-sdk/build-tools/34.0.0
$BT/zipalign -f -p 4 pd/privicord-unsigned.apk pd/privicord-aligned.apk
$BT/apksigner sign --ks ~/blucord-build/bluecord.jks \
  --ks-pass pass:$(cat ~/blucord-build/keystore.pass) \
  --out pd/Privicord-1.0-126.21.apk pd/privicord-aligned.apk
```

Обновления Privicord ставятся поверх (тот же ключ подписи). Установка:
`adb install pd/Privicord-1.0-126.21.apk`.

### Структура правок

- `patch/AndroidManifest.xml` — package/permission/authorities `com.privicord`, label `@string/privicord_name`
- `patch/apktool.yml` — versionCode 126023, versionName `126.21 - Privicord 1.0`
- `patch/res/values/{public,ids,strings}.xml` — pinned-ID: `blue_id_6`/`blue_id_7`, `prefs_privicord`, `privicord_name`
- `patch/res/mipmap-*`, `patch/res/drawable/bluecord_logo_*.png` — чёрные иконки с белым лицом Discord
- `patch/res/xml/prefs_privicord.xml` — настройки шифрования
- `app/src/main/java/mods/crypto/` — age-ядро + `PrivicordCrypto`
- `app/build.gradle` — `applicationId "com.privicord"`

## Наследие Bluecord

- Фикс бесконечного окна «Terms of Service / Privacy Updates» — сохранён.
- Все оригинальные моды Bluecord 2.7.4 работают без изменений.
- Апдейтер bluesmods не применяется к Privicord (отдельное приложение).
