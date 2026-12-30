<div align="center">

<img src="app/src/debug/res/mipmap-xxxhdpi/ic_launcher.png" width="104" height="104" alt="Значок Xtra+">

# Xtra+

**Twitch для Android с расширенным чатом**

Смотри стрим, открывай картинки прямо в чате и сочетай эффекты на смайлах.

![Android 7.0 и новее](https://img.shields.io/badge/Android-7.0%2B-238765?style=flat-square&logo=android&logoColor=white)
![Тестовые сборки](https://img.shields.io/badge/канал-тестовый-7954C9?style=flat-square)
[![AGPL-3.0](https://img.shields.io/badge/лицензия-AGPL--3.0-536174?style=flat-square)](LICENSE)

**[Сборки APK](https://github.com/greatedzz/Xtra-Plus/actions?query=branch%3Axtra-plus+is%3Asuccess)** · [Установка](#install) · [English](#english)

</div>

---

Xtra+ — независимый форк [Xtra](https://github.com/crackededed/Xtra). Его основные отличия заметны в чате. Например, когда зритель присылает ссылку на смайл 7TV, смайл появляется прямо в сообщении. Нажми на него, чтобы открыть исходную страницу.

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

Xtra+ можно установить рядом с оригинальным Xtra. Сборки доступны через GitHub Actions. Для скачивания войди в GitHub в браузере.

1. Открой [успешные сборки Xtra+](https://github.com/greatedzz/Xtra-Plus/actions?query=branch%3Axtra-plus+is%3Asuccess) и выбери свежий запуск **Xtra+ APK**.
2. Прокрути страницу до **Artifacts** и нажми **Xtra-Plus-debug**. GitHub хранит архив 14 дней.
3. Распакуй ZIP в файловом менеджере и открой **Xtra-Plus-debug.apk**.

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

[Open GitHub Actions](https://github.com/greatedzz/Xtra-Plus/actions?query=branch%3Axtra-plus+is%3Asuccess) while signed in. Choose a recent **Xtra+ APK** run, download **Xtra-Plus-debug** under **Artifacts**, extract the ZIP and open the APK. Test builds may use different signing keys.

---

Основано на [Xtra](https://github.com/crackededed/Xtra) версии 2.61.1. Спасибо авторам оригинального клиента и всем участникам проекта. [GNU AGPL v3](LICENSE).
