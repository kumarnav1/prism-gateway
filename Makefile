# Prism developer commands. Ports are overridable, e.g. `make dev ALPHA_PORT=19001 BETA_PORT=19002`
ALPHA_PORT ?= 9001
BETA_PORT  ?= 9002
GATEWAY    ?= http://localhost:8080
ADMIN_TOKEN ?= prism-admin-dev-token

export PRISM_ALPHA_URL       = http://127.0.0.1:$(ALPHA_PORT)/v1
export PRISM_ALPHA_ADMIN_URL = http://127.0.0.1:$(ALPHA_PORT)/admin/config
export PRISM_BETA_URL        = http://127.0.0.1:$(BETA_PORT)/v1
export PRISM_BETA_ADMIN_URL  = http://127.0.0.1:$(BETA_PORT)/admin/config

.PHONY: help db mock-alpha mock-beta build run test eval-routing eval-holdout cache-calibration smoke load verify frontend docker

help:
	@echo "make db                 start Postgres+pgvector (docker compose)"
	@echo "make mock-alpha / mock-beta   start a mock provider (separate terminals)"
	@echo "make build              build the gateway jar"
	@echo "make run                run the gateway on :8080"
	@echo "make frontend           run the Angular console on :4200"
	@echo "make test               unit + integration tests (needs Docker for Testcontainers)"
	@echo "make eval-routing       routing accuracy over data/routing_eval.jsonl"
	@echo "make smoke | load       provided smoke / load tests against GATEWAY"
	@echo "make verify             smoke + load + usage reconciliation + routing eval -> docs/reports/"

db:
	docker compose up -d postgres

mock-alpha:
	python3 mock/mock_provider.py --port $(ALPHA_PORT) --name alpha

mock-beta:
	python3 mock/mock_provider.py --port $(BETA_PORT) --name beta

build:
	cd backend && ./mvnw -q -DskipTests package

run:
	cd backend && java -jar target/prism-gateway.jar

test:
	cd backend && ./mvnw -q test

eval-routing: build
	cd backend && java -jar target/prism-gateway.jar --prism.mode=eval-routing --file=../data/routing_eval.jsonl --out=../docs/reports/routing_eval.json

eval-holdout: build
	cd backend && java -jar target/prism-gateway.jar --prism.mode=eval-routing --file=../data/routing_holdout.jsonl --out=../docs/reports/routing_holdout.json

cache-calibration: build
	cd backend && java -jar target/prism-gateway.jar --prism.mode=cache-calibration --file=../data/sample_requests.jsonl

smoke:
	python3 scripts/smoke_test.py --url $(GATEWAY) --key prism-sk-search-1a2b3c --model fast

load:
	python3 scripts/load_test.py --url $(GATEWAY) --key prism-sk-free-7g8h9i --model fast --requests 30 --concurrency 10 --rpm-limit 10

verify:
	GATEWAY=$(GATEWAY) ADMIN_TOKEN=$(ADMIN_TOKEN) bash scripts/verify.sh

frontend:
	cd frontend && npm start

docker:
	docker compose --profile full up --build
