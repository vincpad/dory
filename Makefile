# Single entry point for every command. Toolchains run in Docker by default,
# so only Docker (+ curl/jq for smoke) is required on the host.
# To use a local toolchain instead: make test-server GO_RUN=

SHELL := /bin/bash
.DEFAULT_GOAL := help

COMPOSE_DEV := docker compose -f compose.yml -f compose.dev.yml

GO_IMAGE ?= golang:1.27-alpine
# Run from inside server/: the host dir is mounted at /src.
GO_RUN ?= docker run --rm \
	-v todo-gomod:/go/pkg/mod \
	-v todo-gobuild:/root/.cache/go-build \
	-v "$(CURDIR)/server":/src -w /src \
	$(GO_IMAGE)

define not_implemented
	@echo "$(1) : pas encore implémenté"
endef

.PHONY: help ci dev down logs ps seed smoke test test-server test-web e2e \
	android-test android-it eval-parse lint lint-server

help: ## List available targets
	@grep -E '^[a-zA-Z_-]+:.*?## ' $(MAKEFILE_LIST) | \
		awk 'BEGIN {FS = ":.*?## "}; {printf "  \033[36m%-14s\033[0m %s\n", $$1, $$2}'

## --- Stack -------------------------------------------------------------

ci: ## Full local check: lint, tests, dev stack, smoke (same as the CI)
	$(MAKE) lint
	$(MAKE) test
	$(MAKE) dev
	$(MAKE) smoke

dev: ## Build and start the dev stack (ports on 127.0.0.1)
	$(COMPOSE_DEV) up -d --build --wait

down: ## Stop the dev stack
	$(COMPOSE_DEV) down

logs: ## Follow container logs
	$(COMPOSE_DEV) logs -f --tail=100

ps: ## Show container status
	$(COMPOSE_DEV) ps

seed: ## Seed dev data (alice@ / bob@example.com, password123) into the dev stack
	./scripts/seed.sh

smoke: ## Run smoke checks against the running dev stack
	./scripts/smoke.sh

## --- Tests -------------------------------------------------------------

test: test-server test-web android-test ## Run all automated tests

test-server: ## Go tests (server)
	cd server && $(GO_RUN) go test ./...

test-web: ## Web checks + Vitest
	$(call not_implemented,test-web)

e2e: ## Playwright against the dev stack
	$(call not_implemented,e2e)

android-test: ## Android JVM unit tests
	$(call not_implemented,android-test)

android-it: ## Android instrumented tests (emulator)
	$(call not_implemented,android-it)

eval-parse: ## MANUAL: replay parse_cases.json against real Gemini (uses quota)
	$(call not_implemented,eval-parse)

## --- Lint --------------------------------------------------------------

lint: lint-server ## All linters

lint-server: ## go vet + gofmt
	cd server && $(GO_RUN) sh -c 'go vet ./... && out=$$(gofmt -l .) && if [ -n "$$out" ]; then echo "gofmt needed:"; echo "$$out"; exit 1; fi'
