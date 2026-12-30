<div align="center">

<img src="docs/banner.jpg" width="100%" alt="Xtra+">

**Twitch для Android с расширенным чатом**

Картинки и GIF в сообщениях · Поиск смайлов · 34 команды эффектов

![Android 7.0 и новее](https://img.shields.io/badge/Android-7.0%2B-238765?style=flat-square&logo=android&logoColor=white)
![Тестовые сборки](https://img.shields.io/badge/канал-тестовый-7954C9?style=flat-square)
[![AGPL-3.0](https://img.shields.io/badge/лицензия-AGPL--3.0-536174?style=flat-square)](LICENSE)

</div>

> **Пара слов от автора**
>
> Я рукожоп. Чтобы вы понимали мой уровень технической подготовки, на момент создания этого форка я ещё уточнял, можно ли всё это сделать с телефона. Оказалось, можно.
>
> Если вы ищете качественный, стабильный клиент, вам [сюда](https://github.com/crackededed/Xtra). Если вам тоже хочется, чтобы кот в чате крутился и был вдвое шире, кнопка чуть ниже.

<div align="center">

[![Скачать APK для Android](https://img.shields.io/badge/Скачать_APK-2.61.1--plus.12-7744DD?style=for-the-badge&logo=android&logoColor=white)](https://github.com/greatedzz/Xtra-Plus/releases/download/v2.61.1-plus.12/Xtra-Plus-2.61.1-plus.12.apk)

[Все выпуски](https://github.com/greatedzz/Xtra-Plus/releases) · [Установка](#install) · [English](#english)

</div>

---

Xtra+ — независимый форк [Xtra](https://github.com/crackededed/Xtra). Если в чат прислали ссылку на смайл 7TV, ты сразу увидишь сам смайл. Нажатие откроет его страницу.

![Как сочетаются эффекты на примере кота](docs/effects.svg)

## Что добавлено

| Функция | Как работает |
| :--- | :--- |
| **Превью** | Картинки и анимированные GIF с поддерживаемых сайтов. Если файл не загрузился, ссылку можно открыть вручную. |
| **Смайлы** | Поиск по части названия, недавние смайлы и наборы текущего канала. Быстрый переход к 7TV, BetterTTV и Twitch. |
| **Эффекты** | 34 команды, включая вращение, растягивание и отражение. Несколько эффектов можно применить к одному смайлу. |
| **Кеш** | Предзагрузка смайлов 7TV и BetterTTV. Можно выбрать объём кеша и ограничить предзагрузку сетью Wi-Fi. |
| **Упоминания** | Собственный звук для сообщений, в которых тебя упомянули. |

Открой **Настройки → Xtra+**, чтобы настроить превью, кеш, прокси для смайлов и звук упоминаний.

<details>
<summary><b>Какие ссылки превращаются в превью?</b></summary>

- **7TV** — ссылки на страницы смайлов и прямые ссылки на файлы.
- **Gifyu** — страницы изображений и поддерживаемые прямые ссылки.
- **GIPHY, Tenor, Imgur** — прямые ссылки на медиа. Для Imgur используй адрес на `i.imgur.com`.
- **Другие источники** — Tubbo, kappalol.fun, iili.io, ImgBB, Postimages, Catbox, Litterbox и поддерживаемые адреса Discord, Twitch, BetterTTV и FrankerFaceZ.

Форматы — JPEG, PNG, GIF и WebP. Для AVIF нужен подходящий декодер. Доступность файла зависит от хостинга. Ссылки на eblo.id и kappa.lol остаются ссылками.

Автозагрузка обращается к внешним хостингам и расходует трафик. На мобильном интернете лучше оставить ограничение размера включённым.

</details>

<details>
<summary><b>Как совместить несколько эффектов?</b></summary>

Выбери смайл, открой «Эффекты» и включи несколько вариантов. Например, чтобы растянуть и вращать смайл, добавь после его имени `ffzW ffzSpin`. Следующему смайлу в том же сообщении можно задать другую комбинацию.

Другие зрители увидят результат, если их клиент поддерживает эти команды. В остальных клиентах коды могут остаться текстом.

[Таблица команд](SPECIFICATION.md)

</details>

<a id="install"></a>

## Установка на Android

Xtra+ можно установить рядом с оригинальным Xtra.

1. [Скачай APK](https://github.com/greatedzz/Xtra-Plus/releases/download/v2.61.1-plus.12/Xtra-Plus-2.61.1-plus.12.apk) на телефон или открой [страницу выпуска](https://github.com/greatedzz/Xtra-Plus/releases/tag/v2.61.1-plus.12) и выбери файл с расширением `.apk` в разделе **Assets**.
2. Открой скачанный файл в «Загрузках» и нажми **Установить**.
3. Открой **Xtra+ → Настройки → Xtra+** и выбери параметры чата.

Вход в GitHub и распаковка архива не нужны. [Контрольная сумма SHA-256](https://github.com/greatedzz/Xtra-Plus/releases/download/v2.61.1-plus.12/SHA256SUMS.txt)

> [!IMPORTANT]
> У тестовых сборок могут различаться подписи. Если Android отклоняет обновление, проверь источник предыдущего APK. Удаление установленной версии может стереть её настройки и данные.

<details>
<summary><b>Сборка из исходников</b></summary>

Понадобятся JDK 21 и Android SDK Platform 37.

```bash
git clone --branch xtra-plus --single-branch https://github.com/greatedzz/Xtra-Plus.git
cd Xtra-Plus
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

APK появится в `app/build/outputs/apk/debug/app-debug.apk`. Идентификатор тестового приложения — `com.github.greatedzz.xtraplus.debug`.

[История разработки](ROADMAP.md) · [Спецификация](SPECIFICATION.md) · [Сценарий сборки](.github/workflows/xtra-plus.yml)

</details>

<a id="english"></a>

## English

Xtra+ is an independent fork of [Xtra for Android](https://github.com/crackededed/Xtra) focused on Twitch chat. It adds inline image and GIF previews, searchable channel emotes, stackable effects, emote caching and custom mention sounds.

[Download the Android APK](https://github.com/greatedzz/Xtra-Plus/releases/download/v2.61.1-plus.12/Xtra-Plus-2.61.1-plus.12.apk) or [browse releases](https://github.com/greatedzz/Xtra-Plus/releases). Open the APK on your phone to install it alongside Xtra. Test builds may use different signing keys.

---

Основано на [Xtra](https://github.com/crackededed/Xtra) версии 2.61.1. Спасибо авторам оригинального клиента и всем участникам проекта. [GNU AGPL v3](LICENSE).
