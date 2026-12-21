package com.ppsuite.core

/** Starting points for a new project. [later] marks the ones the phone can't build yet. */
enum class Template(val label: String, val detail: String, val later: Boolean = false) {
    BLANK("Blank", "An empty folder"),
    WEBSITE("Website", "A page with its own style and script"),
    NODE("Node", "A small JavaScript web server"),
    PYTHON("Python", "A program and a test"),
    C("C", "A program and a Makefile"),
    ANDROID("Android app", "Kotlin, one screen", later = true),
    FLIPPER("Flipper Zero app", "One screen, Back to leave", later = true);

    /** Path to text. [name] has already passed [Names.problem], so it is safe inside code and quotes. */
    fun files(name: String): Map<String, String> {
        val id = name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').let { if (it.isEmpty() || it[0].isDigit()) "app_$it" else it }
        val pkg = "com.example." + if (id in WORDS) "${id}_app" else id
        return when (this) {
            BLANK -> emptyMap()
            WEBSITE -> website(name)
            NODE -> node(name)
            PYTHON -> python(name)
            C -> c(name)
            ANDROID -> android(name, pkg)
            FLIPPER -> flipper(name, id.take(32).trim('_'))
        }.mapValues { (_, text) -> if (text.isEmpty()) "" else text.trimIndent().trimStart('\n').trimEnd() + "\n" }
    }

    private companion object {
        /** Can't be part of a Java or Kotlin package name. */
        val WORDS = ("abstract as assert boolean break byte case catch char class const continue default do double else enum extends false final finally float for fun goto if " +
            "implements import in instanceof int interface is long native new null object package private protected public return short static strictfp super switch synchronized " +
            "this throw throws transient true try typealias typeof val var void volatile when while").split(" ").toSet()
        const val D = "$"
    }

    private fun website(name: String) = mapOf(
        "index.html" to """
            <!DOCTYPE html>
            <html lang="en">
            <head>
              <meta charset="utf-8">
              <meta name="viewport" content="width=device-width, initial-scale=1">
              <title>$name</title>
              <link rel="stylesheet" href="style.css">
            </head>
            <body>
              <main>
                <h1>$name</h1>
                <p>Change <code>index.html</code>, then reload the preview.</p>
                <button id="count" type="button">Pressed 0 times</button>
              </main>
              <script src="app.js"></script>
            </body>
            </html>
        """,
        "style.css" to """
            :root { color-scheme: light dark; }
            body { margin: 0; font: 1.1rem/1.5 system-ui, sans-serif; }
            main { max-width: 40rem; margin: 0 auto; padding: 2rem 1rem; }
            button { font: inherit; padding: 0.6rem 1.2rem; }
        """,
        "app.js" to """
            const button = document.querySelector("#count");
            let presses = 0;

            button.addEventListener("click", () => {
              presses += 1;
              button.textContent = presses === 1 ? "Pressed once" : `Pressed $D{presses} times`;
            });
        """,
        ".gitignore" to "node_modules/\n.env\n",
    )

    private fun node(name: String) = mapOf(
        "package.json" to """
            {
              "name": "${name.lowercase()}",
              "version": "0.1.0",
              "private": true,
              "type": "module",
              "scripts": {
                "start": "node server.js",
                "test": "node --test"
              }
            }
        """,
        "server.js" to """
            import { createServer } from "node:http";
            import { page } from "./page.js";

            const port = process.env.PORT || 3000;

            createServer((request, response) => {
              const { pathname } = new URL(request.url, "http://localhost");
              if (pathname !== "/") {
                response.writeHead(404, { "Content-Type": "text/plain" }).end("Not found");
                return;
              }
              response.writeHead(200, { "Content-Type": "text/html; charset=utf-8" }).end(page("$name"));
            }).listen(port, "127.0.0.1", () => console.log(`Running at http://localhost:$D{port}`));
        """,
        "page.js" to """
            export function page(title) {
              return `<!DOCTYPE html>
            <html lang="en">
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <title>$D{title}</title>
            <h1>$D{title}</h1>
            <p>It works.</p>`;
            }
        """,
        "page.test.js" to """
            import test from "node:test";
            import assert from "node:assert/strict";
            import { page } from "./page.js";

            test("the page shows its title", () => {
              assert.match(page("Hello"), /<h1>Hello<\/h1>/);
            });
        """,
        ".gitignore" to "node_modules/\n.env\n",
    )

    private fun python(name: String) = mapOf(
        "main.py" to """
            def greeting(name):
                return f"Hello, {name}!"


            if __name__ == "__main__":
                print(greeting("$name"))
        """,
        "tests/test_main.py" to """
            import unittest

            from main import greeting


            class GreetingTest(unittest.TestCase):
                def test_uses_the_name(self):
                    self.assertEqual(greeting("Sam"), "Hello, Sam!")


            if __name__ == "__main__":
                unittest.main()
        """,
        "tests/__init__.py" to "",
        ".gitignore" to "__pycache__/\n.venv/\n.env\n",
    )

    private fun c(name: String) = mapOf(
        "main.c" to """
            #include <stdio.h>

            int main(void) {
                printf("Hello from $name\n");
                return 0;
            }
        """,
        "Makefile" to """
            CFLAGS ?= -Wall -Wextra -O2

            run: build/main
            	./build/main

            build/main: main.c
            	mkdir -p build
            	${D}(CC) ${D}(CFLAGS) -o ${D}@ main.c

            clean:
            	rm -rf build

            .PHONY: run clean
        """,
        ".gitignore" to "build/\n",
    )

    private fun android(name: String, pkg: String) = mapOf(
        "settings.gradle.kts" to """
            pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
            dependencyResolutionManagement { repositories { google(); mavenCentral() } }
            rootProject.name = "$name"
            include(":app")
        """,
        "build.gradle.kts" to """
            plugins {
                id("com.android.application") version "8.5.2" apply false
                id("org.jetbrains.kotlin.android") version "1.9.24" apply false
            }
        """,
        "gradle.properties" to """
            org.gradle.jvmargs=-Xmx1536m
            android.useAndroidX=true
        """,
        "app/build.gradle.kts" to """
            plugins {
                id("com.android.application")
                id("org.jetbrains.kotlin.android")
            }

            android {
                namespace = "$pkg"
                compileSdk = 34
                defaultConfig {
                    applicationId = "$pkg"
                    minSdk = 26
                    targetSdk = 34
                    versionCode = 1
                    versionName = "0.1.0"
                }
                compileOptions {
                    sourceCompatibility = JavaVersion.VERSION_17
                    targetCompatibility = JavaVersion.VERSION_17
                }
                kotlinOptions { jvmTarget = "17" }
            }
        """,
        "app/src/main/AndroidManifest.xml" to """
            <?xml version="1.0" encoding="utf-8"?>
            <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                <application
                    android:label="@string/app_name"
                    android:theme="@android:style/Theme.DeviceDefault.DayNight">
                    <activity
                        android:name=".MainActivity"
                        android:exported="true">
                        <intent-filter>
                            <action android:name="android.intent.action.MAIN" />
                            <category android:name="android.intent.category.LAUNCHER" />
                        </intent-filter>
                    </activity>
                </application>
            </manifest>
        """,
        "app/src/main/res/values/strings.xml" to """
            <resources>
                <string name="app_name">$name</string>
                <string name="press_me">Press me</string>
            </resources>
        """,
        "app/src/main/kotlin/${pkg.replace('.', '/')}/MainActivity.kt" to """
            package $pkg

            import android.app.Activity
            import android.os.Bundle
            import android.view.Gravity
            import android.widget.Button
            import android.widget.FrameLayout

            class MainActivity : Activity() {
                override fun onCreate(savedInstanceState: Bundle?) {
                    super.onCreate(savedInstanceState)
                    var presses = 0
                    val button = Button(this)
                    button.setText(R.string.press_me)
                    button.setOnClickListener {
                        presses++
                        button.text = presses.toString()
                    }
                    val middle = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
                    setContentView(FrameLayout(this).apply { addView(button, middle) })
                }
            }
        """,
        ".gitignore" to ".gradle/\nbuild/\nlocal.properties\n*.jks\n*.keystore\n",
    )

    private fun flipper(name: String, id: String) = mapOf(
        "application.fam" to """
            App(
                appid="$id",
                name="$name",
                apptype=FlipperAppType.EXTERNAL,
                entry_point="${id}_app",
                stack_size=2 * 1024,
                fap_category="Examples",
                fap_version="0.1",
            )
        """,
        "$id.c" to """
            #include <furi.h>
            #include <gui/gui.h>
            #include <input/input.h>

            static void draw(Canvas* canvas, void* context) {
                UNUSED(context);
                canvas_set_font(canvas, FontPrimary);
                canvas_draw_str_aligned(canvas, 64, 28, AlignCenter, AlignCenter, "$name");
                canvas_set_font(canvas, FontSecondary);
                canvas_draw_str_aligned(canvas, 64, 46, AlignCenter, AlignCenter, "Press Back to leave");
            }

            static void input(InputEvent* event, void* context) {
                furi_message_queue_put(context, event, FuriWaitForever);
            }

            int32_t ${id}_app(void* p) {
                UNUSED(p);
                FuriMessageQueue* events = furi_message_queue_alloc(8, sizeof(InputEvent));
                ViewPort* view = view_port_alloc();
                view_port_draw_callback_set(view, draw, NULL);
                view_port_input_callback_set(view, input, events);
                Gui* gui = furi_record_open(RECORD_GUI);
                gui_add_view_port(gui, view, GuiLayerFullscreen);

                InputEvent event;
                while(furi_message_queue_get(events, &event, FuriWaitForever) == FuriStatusOk) {
                    if(event.type == InputTypeShort && event.key == InputKeyBack) break;
                }

                gui_remove_view_port(gui, view);
                furi_record_close(RECORD_GUI);
                view_port_free(view);
                furi_message_queue_free(events);
                return 0;
            }
        """,
        ".gitignore" to "dist/\n.ufbt/\n.vscode/\n",
    )
}
