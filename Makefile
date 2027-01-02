# Single entry point for every command. Toolchains run in Docker by default,
# so only Docker (+ curl/jq for smoke) is required on the host.
# To use a local toolchain instead: make test-server GO_RUN=

SHELL := /bin/bash
.DEFAULT_GOAL := help

COMPOSE_DEV := docker compose -f compose.yml -f compose.dev.yml

GO_IMAGE ?= golang:1.27-alpine
# Run from inside server/: the repo is mounted (tests read shared/fixtures).
GO_RUN ?= docker run --rm \
	-v todo-gomod:/go/pkg/mod \
	-v todo-gobuild:/root/.cache/go-build \
	-v "$(CURDIR)":/repo -w /repo/server \
	$(GO_IMAGE)

NODE_IMAGE ?= node:26-alpine
# Repo root mounted (web tests read shared/fixtures); node_modules in a volume
# so the host tree stays clean and Linux-native binaries never mix with macOS.
NODE_RUN ?= docker run --rm \
	-v "$(CURDIR)":/repo -w /repo/web \
	-v todo-web-nm:/repo/web/node_modules \
	-v todo-npm-cache:/root/.npm \
	$(NODE_IMAGE)
WEB_DEPS := ../scripts/web-deps.sh

# Android builds run on the host: the emulator and adb need it anyway.
ANDROID_SDK ?= $(or $(ANDROID_HOME),$(wildcard /opt/homebrew/share/android-commandlinetools))
ANDROID_JAVA ?= $(or $(JAVA_HOME),$(shell /usr/libexec/java_home -v 21 2>/dev/null))

define not_implemented
	@echo "$(1) : pas encore implémenté"
endef

.PHONY: help ci dev dev-device down logs ps seed smoke web-dev test test-server test-web e2e \
	android-test android-it emulator emulator-gui eval-parse lint lint-server lint-web lint-android \
	firmware firmware-test firmware-sim firmware-sounds firmware-flash firmware-publish firmware-fonts \
	firmware-console firmware-shot

help: ## List available targets
	@grep -E '^[a-zA-Z_-]+:.*?## ' $(MAKEFILE_LIST) | \
		awk 'BEGIN {FS = ":.*?## "}; {printf "  \033[36m%-14s\033[0m %s\n", $$1, $$2}'

## --- Stack -------------------------------------------------------------

ci: ## Full local check: lint, tests, dev stack, smoke, e2e (same as the CI)
	$(MAKE) lint
	$(MAKE) test
	$(MAKE) dev
	$(MAKE) smoke
	$(MAKE) e2e

dev: ## Build and start the dev stack (ports on 127.0.0.1)
	$(COMPOSE_DEV) up -d --build --wait

dev-device: ## Dev stack also reachable from the LAN on port 8092 (e-ink board; home network only)
	$(COMPOSE_DEV) -f compose.device.yml up -d --build --wait
	@echo "Serveur pour la carte : http://$$(ipconfig getifaddr en0):8092 (réseau local uniquement)"

down: ## Stop the dev stack
	$(COMPOSE_DEV) -f compose.device.yml down

logs: ## Follow container logs
	$(COMPOSE_DEV) logs -f --tail=100

ps: ## Show container status
	$(COMPOSE_DEV) ps

seed: ## Seed dev data (alice@ / bob@example.com, password123) into the dev stack
	./scripts/seed.sh

smoke: ## Run smoke checks against the running dev stack
	./scripts/smoke.sh

web-dev: ## Vite dev server on http://127.0.0.1:5173 (needs make dev for the API)
	$(COMPOSE_DEV) --profile web up web

## --- Tests -------------------------------------------------------------

test: test-server test-web android-test ## Run all automated tests

test-server: ## Go tests (server)
	cd server && $(GO_RUN) go test ./...

test-web: ## svelte-check + Vitest
	$(NODE_RUN) sh -c '$(WEB_DEPS) && npm run check && npm test'

e2e: ## Playwright against the dev stack (make dev first); screenshot in web/test-results/
	./scripts/e2e.sh

## --- Firmware e-ink (ESP32-S3) -----------------------------------------------

IDF_RUN = docker run --rm -v "$(CURDIR)/firmware":/project -w /project espressif/idf:v5.5.6
# Every build gets its own version (Réglages → Mise à jour compares it with the
# server's): the last tag, the commit, then the build time.
FW_VERSION ?= $(shell git describe --tags --always 2>/dev/null)+$(shell date +%m%d.%H%M)
FW_VERSION := $(FW_VERSION)
EINK_PY ?= $(shell brew --prefix esptool 2>/dev/null)/libexec/bin/python
EINK_PORT ?= $(firstword $(wildcard /dev/cu.usbmodem*))

firmware: ## Build the e-ink firmware (ESP-IDF in Docker), version FW_VERSION
	docker run --rm -e FAROUK_VERSION="$(FW_VERSION)" -v "$(CURDIR)/firmware":/project -w /project \
		espressif/idf:v5.5.6 idf.py reconfigure build

firmware-test: ## Unit tests of the firmware's portable core (host build)
	$(IDF_RUN) bash -c 'cmake -S host -B build-host >/dev/null && cmake --build build-host -j8 && ./build-host/tests'

firmware-sim: ## Render every firmware screen to PNG in firmware/build-host/screens/
	$(IDF_RUN) bash -c 'cmake -S host -B build-host >/dev/null && cmake --build build-host -j8 && mkdir -p build-host/screens && ./build-host/sim build-host/screens'

firmware-sounds: ## Write the generated sounds as WAV in firmware/build-host/wav/ (afplay to listen)
	$(IDF_RUN) bash -c 'cmake -S host -B build-host >/dev/null && cmake --build build-host -j8 && mkdir -p build-host/wav && ./build-host/sounds build-host/wav'

firmware-flash: ## Flash the board over USB (esptool on the Mac: brew install esptool)
	cd firmware/build && esptool --chip esp32s3 -p $(EINK_PORT) -b 921600 write-flash @flash_args

firmware-publish: firmware ## Offer a new firmware build to the displays of the make dev stack (OTA)
	$(COMPOSE_DEV) exec -T pocketbase mkdir -p /pb/pb_data/firmware
	$(COMPOSE_DEV) cp firmware/build/farouk.bin pocketbase:/pb/pb_data/firmware/farouk.bin
	@echo "Offered: $(FW_VERSION) (Réglages → Mise à jour on the display)"

firmware-fonts: ## Regenerate the bitmap fonts (Inter) of the firmware
	docker run --rm -v "$(CURDIR)/firmware":/fw -w /fw python:3.12-slim bash -c 'apt-get update -qq >/dev/null && apt-get install -y -qq fonts-inter >/dev/null && pip install -q pillow fonttools && python tools/gen_fonts.py core/fonts_data.cpp'

firmware-console: ## Keep the board's USB console open (other commands go through it)
	$(EINK_PY) -u firmware/tools/eink.py serve

firmware-shot: ## Screenshot of the board's panel to firmware/build/shot.png
	$(EINK_PY) firmware/tools/eink.py shot firmware/build/shot.png

android-test: ## Android JVM unit tests (host SDK; skipped with a warning without it)
	@if [ -z "$(ANDROID_SDK)" ]; then \
		echo "android-test : SDK Android introuvable (ANDROID_HOME), tests Android ignorés"; \
	else \
		cd android && ANDROID_HOME="$(ANDROID_SDK)" JAVA_HOME="$(ANDROID_JAVA)" ./gradlew --no-daemon -q testDebugUnitTest; \
	fi

android-it: ## Android instrumented tests on the emulator against make dev (scripts/emulator.sh first)
	./scripts/android-it.sh

emulator: ## Start the headless test emulator (AVD todo_api)
	./scripts/emulator.sh

emulator-gui: ## Start the emulator with a window, install the debug app, forward the dev stack
	WINDOW=1 ANDROID_HOME="$(ANDROID_SDK)" ./scripts/emulator.sh
	cd android && ANDROID_HOME="$(ANDROID_SDK)" JAVA_HOME="$(ANDROID_JAVA)" ./gradlew -q installDebug
	"$(ANDROID_SDK)/platform-tools/adb" -e shell pm grant io.github.vincpad.farouk android.permission.ACCESS_LOCAL_NETWORK
	"$(ANDROID_SDK)/platform-tools/adb" -e shell pm grant io.github.vincpad.farouk android.permission.POST_NOTIFICATIONS
	"$(ANDROID_SDK)/platform-tools/adb" -e shell am start -n io.github.vincpad.farouk/.MainActivity >/dev/null

eval-parse: ## MANUAL: replay parse_cases.json against real Gemini (uses quota). ARGS="-only=recurrence"
	@test -f .env || { echo "eval-parse needs GEMINI_API_KEY in .env"; exit 2; }
	docker run --rm --env-file .env \
		-v todo-gomod:/go/pkg/mod -v todo-gobuild:/root/.cache/go-build \
		-v "$(CURDIR)":/repo -w /repo/server \
		$(GO_IMAGE) go run ./cmd/evalparse $(ARGS)

## --- Lint --------------------------------------------------------------

lint: lint-server lint-web lint-android ## All linters

lint-server: ## go vet + gofmt
	cd server && $(GO_RUN) sh -c 'go vet ./... && out=$$(gofmt -l .) && if [ -n "$$out" ]; then echo "gofmt needed:"; echo "$$out"; exit 1; fi'

lint-android: ## ktlint (host SDK; skipped with a warning without it)
	@if [ -z "$(ANDROID_SDK)" ]; then \
		echo "lint-android : SDK Android introuvable (ANDROID_HOME), ktlint ignoré"; \
	else \
		cd android && ANDROID_HOME="$(ANDROID_SDK)" JAVA_HOME="$(ANDROID_JAVA)" ./gradlew --no-daemon -q ktlintCheck; \
	fi

lint-web: ## prettier + eslint
	$(NODE_RUN) sh -c '$(WEB_DEPS) && npm run lint'
