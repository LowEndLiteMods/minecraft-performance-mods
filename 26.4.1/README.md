# Исходники LiteRec для Minecraft 26.4–26.4.1

| Параметр | Значение |
|---|---|
| Версия-вариант | 26.4.1 |
| Поддерживаемые версии Minecraft | **26.4–26.4.1** (`>=26.4 <26.5`) |
| Готовый мод | [`LiteRec-26.1-26.4.1.jar`](../LiteRec-26.1-26.4.1.jar) — общий JAR для Minecraft 26.1–26.4.1 |
| Java | 25+ |
| Fabric Loader | >=0.20.1 |
| Fabric API / Mod Menu | не требуются |

В этой папке — исходники адаптера для Minecraft 26.4–26.4.1 и Gradle-файлы варианта.
Внутренний id варианта — `mc2641`, пакет — `com.eterna.literec.mc2641`.

## Изменения по сравнению с 26.3

1. `Fabric1201PlatformBridge.java` — `MouseHandler#xpos()` / `ypos()` удалены в 26.4; заменены на `getScaledXPos(Window)` / `getScaledYPos(Window)`.
2. `capture/AsyncPboCapturer.java` — `com.mojang.renderpearl.backend.opengl.GlTexture` стал package-private в 26.4; вызов публичного `glId()` через кэшированную рефлексию с проверкой имени класса.
3. `gui/LiteRecConfigScreen.java` — сигнатура `Screen#extractRenderState` изменена с `(GuiGraphicsExtractor, int, int, float)` на `(GuiGraphicsExtractor)`, координаты курсора берутся через `context.mouseX()` / `context.mouseY()`.
4. `VersionRouter.java` — добавлены маршруты `"26.4" -> "mc2641"` и `"26.4.1" -> "mc2641"`.
