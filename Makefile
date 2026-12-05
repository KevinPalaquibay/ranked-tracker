SHELL := /bin/bash
VERSION ?= $(shell git rev-parse --short HEAD 2>/dev/null || echo dev)
LOAD_ENV = set -a; if [ -f .env ]; then . ./.env; fi; set +a
DIR ?= data/raw

.PHONY: help env up down run test build image image-bad probe import psql

help:  ## list targets
	@grep -E '^[a-z-]+:.*## ' $(MAKEFILE_LIST) | awk -F':.*## ' '{printf "  %-10s %s\n", $$1, $$2}'

env:  ## create .env from the example (never overwrites)
	@if [ -f .env ]; then echo ".env already exists"; else cp .env.example .env && echo "created .env: open it and fill in APEX_API_KEY"; fi

up:  ## start Postgres, Prometheus and Grafana
	docker compose up -d --wait postgres
	docker compose up -d prometheus grafana

down:  ## stop them (data is kept in Docker volumes)
	docker compose down

run:  ## run the app on http://localhost:8000 with your .env
	@$(LOAD_ENV); ./gradlew bootRun

test:  ## unit + integration tests (Docker must be running for Testcontainers)
	./gradlew test

build:  ## build the jar
	./gradlew bootJar

image:  ## build patchday/rt-api and patchday/rt-poller tagged with the git SHA
	docker build --build-arg APP_VERSION=$(VERSION) -t patchday/rt-api:$(VERSION) .
	docker tag patchday/rt-api:$(VERSION) patchday/rt-poller:$(VERSION)
	@echo "built patchday/rt-api:$(VERSION) and patchday/rt-poller:$(VERSION)"

image-bad:  ## build a staged bad release: make image-bad NAME=500-on-status
	docker build --build-arg APP_VERSION=$(VERSION)-$(NAME) --build-arg BAD_RELEASE=$(NAME) -t patchday/rt-api:$(VERSION)-$(NAME) .
	@echo "built patchday/rt-api:$(VERSION)-$(NAME)"

probe:  ## record a session to data/raw with the dependency-free probe
	@$(LOAD_ENV); caffeinate -i python3 tools/probe.py

import:  ## load probe files into Postgres and rebuild: make import DIR=data/raw
	@$(LOAD_ENV); ./gradlew bootRun --args='--rt.mode=import --rt.import-dir=$(abspath $(DIR)) --spring.main.web-application-type=none'

psql:  ## open a SQL shell on the local database
	docker compose exec postgres psql -U rt -d ranked_tracker
