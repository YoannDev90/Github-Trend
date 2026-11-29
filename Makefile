SHELL := /bin/bash

CARGO ?= cargo
GRADLE ?= ./gradlew
RUST_LIB := core/target/debug/libgh_trend_core.so
BINDINGS_OUT := composeApp/src/commonMain/kotlin

.PHONY: help core-test core-build bindings languages desktop-run android-build install-linux install-android clean

help:
	@echo "core-test      run the Rust unit tests"
	@echo "bindings       regenerate the Kotlin UniFFI bindings from the built cdylib"
	@echo "languages      regenerate data/languages.json (Octoverse base + monthly GitHub counts)"
	@echo "desktop-run    run the Compose desktop app (builds the core first)"
	@echo "android-build  assemble the debug APK (needs ANDROID_HOME, the NDK and the Rust Android targets)"
	@echo "install-linux  install the newest published build in ~/.local (scripts/install.sh)"
	@echo "install-android  install the newest published APK over adb"
	@echo "clean          remove Rust and Gradle build outputs"

core-test:
	cd core && $(CARGO) test

core-build:
	cd core && $(CARGO) build

bindings: core-build
	cd core && $(CARGO) run --bin uniffi-bindgen -- generate \
		--library target/debug/libgh_trend_core.so \
		--language kotlin \
		--out-dir ../$(BINDINGS_OUT) \
		--no-format

languages:
	python3 scripts/generate_languages.py

desktop-run:
	$(GRADLE) :composeApp:run

android-build:
	$(GRADLE) :androidApp:assembleDebug

install-linux:
	./scripts/install.sh

install-android:
	./scripts/install.sh --platform android

clean:
	cd core && $(CARGO) clean
	$(GRADLE) clean
