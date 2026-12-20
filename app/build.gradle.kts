plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.example.learnitall"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.learnitall"
        // Android TV boxes ship 7.0+; Leanback + foreground APIs need 23+.
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.leanback)
    implementation(libs.glide)
}

// ---------------------------------------------------------------------------
// yt-dlp resolver auto-start: building / Run-ing the app also brings the
// resolver up on :8765 (skipped when it is already listening). The build
// NEVER fails because of this — it prints guidance instead.
// ---------------------------------------------------------------------------
val ensureResolver by tasks.registering {
    group = "wondershelf"
    description = "Starts tools/ytdlp-server on :8765 if it is not already running"
    doFirst {
        val port = 8765
        fun listening(): Boolean = try {
            java.net.Socket("127.0.0.1", port).use { true }
        } catch (ignored: Exception) {
            false
        }
        if (listening()) {
            println("[resolver] already running on :$port")
            return@doFirst
        }
        val script = rootProject.file("tools/ytdlp-server/server.py")
        if (!script.exists()) {
            println("[resolver] ${script} not found — skipping auto-start")
            return@doFirst
        }
        val osName = System.getProperty("os.name").orEmpty().lowercase()
        val commands =
            if (osName.contains("win")) listOf("python", "py")
            else listOf("python3", "python")
        val log = rootProject.file("tools/ytdlp-server/data/resolver-auto.log")
        log.parentFile?.mkdirs()

        var started = false
        for (cmd in commands) {
            val process = try {
                ProcessBuilder(cmd, script.absolutePath, "--port", port.toString())
                    .directory(rootProject.projectDir)
                    .redirectOutput(ProcessBuilder.Redirect.appendTo(log))
                    .redirectError(ProcessBuilder.Redirect.appendTo(log))
                    .start()
            } catch (ignored: Exception) {
                continue // python not on PATH under this name — try next
            }
            // Wait until the port accepts connections (or the process dies).
            for (attempt in 1..20) {
                if (listening()) {
                    println("[resolver] auto-started with $cmd (log: $log)")
                    started = true
                    break
                }
                if (!process.isAlive) break
                Thread.sleep(250)
            }
            if (started) break
            println("[resolver] $cmd started but exited (code ${process.exitValue()}) — see $log")
        }
        if (!started) {
            println("[resolver] could not auto-start — install deps and run manually:")
            println("    python3 -m pip install -r tools/ytdlp-server/requirements.txt")
            println("    python3 tools/ytdlp-server/server.py --port 8765")
            println("    (Windows: double-click start-resolver.bat, add --startup for auto-run)")
        }
    }
}

tasks.configureEach {
    if (name == "assembleDebug" || name == "installDebug" || name == "assembleRelease") {
        dependsOn(ensureResolver)
    }
}