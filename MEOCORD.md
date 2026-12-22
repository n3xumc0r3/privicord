# Meocord

Форк **Bluecord 2.7.4** (TOS-fix включён) с собственным пакетом и встроенным
шифрованием в формате **age**. Локальная сборка подписана своим ключом и
**не конфликтует** с уже установленным (скачанным) Bluecord — они ставятся
рядом как два разных приложения.

## Почему больше нет конфликта

| | Официальный Bluecord | Meocord |
|---|---|---|
| Package | `com.bluecord` | `com.meocord` |
| versionCode / versionName | 126021 / `126.21 - Stable` | 126022 / `126.21 - Meocord 1.0` |
| Подпись | ключ bluesmods | локальный ключ (`~/blucord-build/bluecord.jks`) |
| Провайдеры / permission | `com.bluecord.*` | `com.meocord.file-provider`, `com.meocord.firebaseinitprovider`, `com.meocord.workmanager-init`, `com.meocord.permission.CONNECT` |
| Иконка / подпись лаунчера | логотип Bluecord | кот на blurple + имя **Meocord** |

Android считает это двумя независимыми приложениями: установка Meocord не
требует удаления Bluecord, сессии у них separate (у каждой свой логин).

## Age-шифрование (E2EE для текста)

Реализация формата [age](https://age-encryption.org/v1) (X25519 +
ChaCha20-Poly1305 + HKDF-SHA-256 + Bech32), чистый Kotlin без внешних
зависимостей — `app/src/main/java/mods/crypto/age/`. Проверена интеропами
против официального Go-клиента `age` v1.2.1 (см. «Тесты» ниже).

### Настройка (один раз на устройстве)

1. `Настройки Bluecord → Mods → Meocord Encryption → My Age Identity → Generate`
2. «Show public key» — скопируйте `age1...` и отправьте собеседнику.
3. Собеседник делает то же самое, и вы добавляете друг друга:
   `Meocord Encryption → Contacts (Recipients) → Add contact`.

### Использование

- **Зашифровать сообщение**: удержать любое текстовое сообщение →
  **Copy Encrypted** → выбрать контакт → зашифрованный блок попадёт в буфер
  обмена → вставить в чат и отправить.
- **Расшифровать**: удержать сообщение с блоком
  `-----BEGIN AGE ENCRYPTED FILE-----` → **Decrypt** (работает, если оно
  зашифровано для ВАШЕГО публичного ключа).
- **Произвольный текст**: `Meocord Encryption → Encrypt / Decrypt Text Tool`.
- Полная совместимость с CLI: `age -r age1...` расшифровывает то, что
  шифрует Meocord, и наоборот (`age-keygen` ключи можно импортировать как есть).

### Границы

- Discord по-прежнему видит факт отправки и размер сообщения; защищено
  только содержимое.
- Секретный ключ хранится в SharedPreferences приложения и никуда не уходит.

## Сборка

Требуются инструменты из `~/blucord-build` (JDK 17, Gradle 8.7, Android SDK,
apktool 2.11.1 — сборка именно 2.11.x, т.к. 2.8.1 падает на pinned-ресурсах
`public.xml`) и стоковый Discord 126.21 (лежит в `pd/`).

```bash
cd ~/blucord
# 1. компиляция mods (приложение собирается как com.meocord)
JAVA_HOME=~/blucord-build/tools/jdk-17.0.21.1+2 \
  ~/blucord-build/tools/gradle-8.7/bin/gradle :app:assembleDebug --no-daemon

# 2. декомпиляция результата gradle и перенос mods/** в дерево
java -jar ~/blucord-build/tools/apktool_2.8.1.jar d -f \
  -o /tmp/meocord-gradle-d app/build/outputs/apk/debug/app-debug.apk
TREE=~/blucord-build/decompiled      # финальное дерево (сток + прошлые оверлеи)
rm -rf $TREE/smali_classes4/mods && mkdir -p $TREE/smali_classes4/mods
for d in /tmp/meocord-gradle-d/smali*/mods; do cp -r $d/. $TREE/smali_classes4/mods/; done

# 3. наложение оверлея patch/
cp patch/AndroidManifest.xml patch/apktool.yml $TREE/
cp -r patch/res/. $TREE/res/
for d in patch/smali*; do cp -r $d/. $TREE/$(basename $d)/; done

# 4. сборка, выравнивание, подпись
java -jar ~/blucord-build/tools/apktool_2.11.1.jar b $TREE -o pd/meocord-unsigned.apk
BT=~/blucord-build/android-sdk/build-tools/34.0.0
$BT/zipalign -f -p 4 pd/meocord-unsigned.apk pd/meocord-aligned.apk
$BT/apksigner sign --ks ~/blucord-build/bluecord.jks \
  --ks-pass pass:$(cat ~/blucord-build/keystore.pass) \
  --out pd/Meocord-1.0-126.21.apk pd/meocord-aligned.apk
```

Последующие сборки подписываются тем же ключом → обновления ставятся поверх.
Установить на устройство: `adb install pd/Meocord-1.0-126.21.apk`.

### Структура правок в репо

- `patch/AndroidManifest.xml` — package/permission/authorities `com.meocord`, label `@string/meocord_name`
- `patch/apktool.yml` — versionCode 126022, versionName `126.21 - Meocord 1.0`
- `patch/res/values/public.xml` + `ids.xml` + `strings.xml` — закреплённые ID:
  `blue_id_6`/`blue_id_7` (0x7f0a11b0/1), `prefs_meocord` (0x7f15000f), `meocord_name` (0x7f122bc3)
- `patch/res/mipmap-*` — иконка (adaptive foreground всех плотностей + legacy)
- `patch/res/xml/prefs_meocord.xml`, `prefs_base.xml` — настройки
- `patch/res/layout/widget_chat_list_actions.xml` — кнопки меню сообщения
- `app/src/main/java/mods/crypto/age/` — ядро age
- `app/src/main/java/mods/crypto/MeocordCrypto.kt` — фасад + диалоги
- `app/src/main/java/mods/preference/Age{Key,Contacts,Tool}Preference.kt` — настройки
- `app/src/main/java/mods/view/SheetConfig.java`, `mods/preference/Tab.java` — точки интеграции
- `app/build.gradle` — `applicationId "com.meocord"` (BuildConfig собирается уже с ним)

## Тесты

Ядро проверено на JVM против официального `age` v1.2.1 (linux-amd64):

- roundtrip 0 … 300 000 байт, 1 и 3 получателя (границы чанков 64 KiB);
- расшифровка файлов, созданных Go `age` (текст и 200 КБ, побайтово);
- Go `age -d` расшифровывает файлы Meocord (текст и 200 КБ, `cmp` OK);
- отвержение: чужой ключ, подмена байта, мусор, non-canonical base64,
  неверный bech32-чек-сум;
- ключи `age-keygen` (`AGE-SECRET-KEY-1...` / `age1...`) парсятся как есть,
  включая комментарий-преамбулу файла ключа.

## Наследие Bluecord

- Фикс бесконечного окна «Terms of Service / Privacy Updates» (smali-оверлей
  `patch/smali*/...tos/...`, `forceClearRequiredAction`) — сохранён и проверен
  в собранном APK.
- Все оригинальные моды Bluecord 2.7.4 работают без изменений.
- Апдейтер bluesmods по-прежнему показывает обновления Bluecord — их ставить
  НЕ нужно (и не получится поверх Meocord): это отдельное приложение.
