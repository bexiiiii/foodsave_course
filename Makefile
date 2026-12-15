# ──────────────────────────────────────────────────────────────────
# FoodSave Backend — Makefile (developer cheat sheet)
# Каждая цель самодокументирована: `make help`.
# ──────────────────────────────────────────────────────────────────

.DEFAULT_GOAL := help

SHELL := /bin/bash

# Список всех сервисов (используется в matrix целях)
SERVICES := api-gateway auth-service user-service partner-service file-service \
            pos-integration-service box-service \
            order-service payment-service notification-service \
            loyalty-service analytics-service \
            support-service admin-platform-service

# Registry для Docker push
REGISTRY ?= ghcr.io/foodsave
TAG ?= $(shell git rev-parse --short HEAD 2>/dev/null || echo "dev")

# Helm umbrella context
HELM_RELEASE ?= foodsave-platform
NS ?= foodsave-dev
ENV ?= dev

# ──────────────────────────────────────────────────────────────────
# 📖  Help
# ──────────────────────────────────────────────────────────────────
.PHONY: help
help: ## Show all available targets
	@awk 'BEGIN{FS=":.*##"; printf "\n\033[1mFoodSave Backend Makefile\033[0m\n"} \
	/^[a-zA-Z0-9_.-]+:.*##/{printf "  \033[36m%-28s\033[0m %s\n", $$1, $$2}' $(MAKEFILE_LIST)
	@echo ""

# ──────────────────────────────────────────────────────────────────
# 🏗️  Build
# ──────────────────────────────────────────────────────────────────
.PHONY: compile test build clean
compile: ## Compile all Java modules
	./gradlew --no-daemon compileJava

test: ## Run unit tests (skip integration)
	./gradlew --no-daemon test

test-integration: ## Run Testcontainers integration tests (requires Docker)
	./gradlew --no-daemon test -PincludeTags=integration

build: ## Full build with tests
	./gradlew --no-daemon build

clean: ## Clean all build artifacts
	./gradlew --no-daemon clean

bootjar-%: ## Build bootJar for specific service (e.g. make bootjar-order-service)
	./gradlew --no-daemon :services:$*:bootJar

# ──────────────────────────────────────────────────────────────────
# 🐳  Docker
# ──────────────────────────────────────────────────────────────────
.PHONY: docker-build docker-build-all docker-push
docker-build-%: ## Build Docker image for a service (e.g. make docker-build-order-service)
	docker build --build-arg SERVICE=$* -t $(REGISTRY)/$*:$(TAG) .

docker-build-all: ## Build all 18 Docker images
	@for svc in $(SERVICES); do \
	  echo "→ Building $$svc"; \
	  docker build --build-arg SERVICE=$$svc -t $(REGISTRY)/$$svc:$(TAG) . || exit 1; \
	done

docker-push-%: ## Push specific image to registry
	docker push $(REGISTRY)/$*:$(TAG)

docker-push-all: ## Push all images
	@for svc in $(SERVICES); do docker push $(REGISTRY)/$$svc:$(TAG); done

# ──────────────────────────────────────────────────────────────────
# ⛵  Local dev (docker-compose)
# ──────────────────────────────────────────────────────────────────
.PHONY: up down logs
up: ## Start local infrastructure (postgres, redis, rabbitmq, keycloak, vault, ...)
	docker compose up -d

down: ## Stop and remove containers
	docker compose down

logs: ## Tail logs of all local services
	docker compose logs -f

reset-db: ## Drop and recreate all Postgres databases (DANGER — destroys data)
	@echo "⚠️  Dropping all foodsave_* databases"
	@docker exec foodsave-postgres psql -U foodsave -c \
	  "SELECT 'DROP DATABASE IF EXISTS ' || datname || ';' FROM pg_database WHERE datname LIKE 'foodsave_%';" \
	  | grep DROP | docker exec -i foodsave-postgres psql -U foodsave

# ──────────────────────────────────────────────────────────────────
# ☸️  Kubernetes / Helm
# ──────────────────────────────────────────────────────────────────
.PHONY: helm-lint helm-template helm-install helm-uninstall
helm-lint: ## Lint Helm charts
	helm lint infra/helm/foodsave-service
	helm dependency update infra/helm/umbrella
	helm template foodsave infra/helm/umbrella -f infra/helm/umbrella/values/$(ENV).yaml > /tmp/rendered-$(ENV).yaml
	@echo "Rendered → /tmp/rendered-$(ENV).yaml ($(shell wc -l < /tmp/rendered-$(ENV).yaml) lines)"

helm-install: ## Helm install/upgrade umbrella to current kubectl context
	helm dependency update infra/helm/umbrella
	helm upgrade --install $(HELM_RELEASE) infra/helm/umbrella \
	  -n $(NS) --create-namespace \
	  -f infra/helm/umbrella/values.yaml \
	  -f infra/helm/umbrella/values/$(ENV).yaml \
	  --set global.image.tag=$(TAG) \
	  --atomic --timeout 10m

helm-uninstall: ## Helm uninstall everything
	helm uninstall $(HELM_RELEASE) -n $(NS)

skaffold-dev: ## Watch-mode local development with skaffold + kind
	skaffold dev --profile=dev --port-forward

# ──────────────────────────────────────────────────────────────────
# 🔐  Ansible (one-time infra bootstrap)
# ──────────────────────────────────────────────────────────────────
.PHONY: ansible-deps ansible-bootstrap ansible-vault ansible-keycloak
ansible-deps: ## Install Ansible collections (kubernetes, community.docker)
	ansible-galaxy collection install -r infra/ansible/requirements.yml

ansible-bootstrap: ## Bootstrap k8s cluster (ingress, cert-manager, vault, otel)
	ansible-playbook infra/ansible/cluster-bootstrap.yml -i infra/ansible/inventory/$(ENV)

ansible-vault: ## Provision Vault: enable kubernetes auth, create policies + roles for 18 services
	ansible-playbook infra/ansible/vault-provision.yml -i infra/ansible/inventory/$(ENV)

ansible-keycloak: ## Configure Keycloak realm, clients, roles
	ansible-playbook infra/ansible/keycloak-realm.yml -i infra/ansible/inventory/$(ENV)

# ──────────────────────────────────────────────────────────────────
# 📊  Observability
# ──────────────────────────────────────────────────────────────────
.PHONY: load-test
load-test: ## Run Gatling load test (FOODSAVE_BASE_URL + FOODSAVE_JWT envs required)
	cd infra/gatling && ./gradlew gatlingRun

# ──────────────────────────────────────────────────────────────────
# 📚  Documentation
# ──────────────────────────────────────────────────────────────────
.PHONY: docs-dev docs-build
docs-dev: ## Run Mintlify docs locally
	cd docs && mintlify dev

docs-build: ## Validate docs structure
	cd docs && mintlify broken-links

# ──────────────────────────────────────────────────────────────────
# 🔍  Quality gates
# ──────────────────────────────────────────────────────────────────
.PHONY: owasp-check
owasp-check: ## OWASP Dependency Check (CVE scan)
	./gradlew --no-daemon dependencyCheckAggregate

# ──────────────────────────────────────────────────────────────────
# 🚀  CI shortcuts
# ──────────────────────────────────────────────────────────────────
.PHONY: ci
ci: clean compile test ## What runs in GitHub Actions
	@echo "✓ CI passed locally"

# ──────────────────────────────────────────────────────────────────
# 🖥️  Сервер (docker compose на одном хосте). SERVER=user@host, по умолчанию dev.
#     Прод: PROD=1 (или SERVER=root@SERVER.IP SERVER_KEY=~/.ssh/hoster_ed25519).
#     Полное описание — OPERATIONS.md.
# ──────────────────────────────────────────────────────────────────
ifeq ($(PROD),1)
SERVER ?= root@SERVER.IP
SERVER_KEY ?= ~/.ssh/hoster_ed25519
endif
SERVER ?= root@DEV.SERVER.IP
SERVER_KEY ?=
SSH_OPTS := -o BatchMode=yes $(if $(SERVER_KEY),-i $(SERVER_KEY))
REMOTE := ssh $(SSH_OPTS) $(SERVER)
DEPLOY := /opt/foodsave/infra/server/deploy.sh

.PHONY: server-status server-push server-deploy server-deploy-all server-deploy-svc server-rollback server-logs server-backup server-restore-check server-move
server-push: ## Отправить origin/main на сервер с локальным репозиторием (прод): /opt/foodsave.git
	@git fetch -q origin
	@GIT_SSH_COMMAND="ssh $(SSH_OPTS)" git push -f "ssh://$(SERVER)/opt/foodsave.git" origin/main:refs/heads/main
	@$(REMOTE) 'git --git-dir=/opt/foodsave.git log --oneline -1 main'

# Веб-панели — отдельные репозитории рядом с этим (пути можно переопределить).
ADMIN_REPO ?= ../../foodsave_admin_web
PARTNER_REPO ?= ../../foodsave_partner_web
WEB_REPO = $(if $(filter admin,$(APP)),$(ADMIN_REPO),$(if $(filter partner,$(APP)),$(PARTNER_REPO)))

.PHONY: web-push web-deploy
web-push: ## Отправить текущий HEAD панели на сервер: make web-push APP=admin|partner PROD=1
	@test -n "$(WEB_REPO)" || (echo 'укажите APP=admin или APP=partner' && exit 1)
	@$(REMOTE) 'test -d /opt/foodsave-$(APP).git || git init -q --bare --initial-branch=main /opt/foodsave-$(APP).git'
	@cd $(WEB_REPO) && GIT_SSH_COMMAND="ssh $(SSH_OPTS)" git push -q -f "ssh://$(SERVER)/opt/foodsave-$(APP).git" HEAD:refs/heads/main
	@$(REMOTE) 'git --git-dir=/opt/foodsave-$(APP).git log --oneline -1 main'

web-deploy: ## Собрать и выкатить панель: make web-deploy APP=admin|partner|all PROD=1
	@test -n "$(APP)" || (echo 'укажите APP=admin|partner|all' && exit 1)
	@$(REMOTE) '/opt/foodsave/infra/server/deploy-web.sh $(APP)'

server-move: ## Переезд одной командой: make server-move FROM=root@old TO=root@new [ARGS="--domain x --freeze"]
	@test -n "$(FROM)" -a -n "$(TO)" || (echo 'укажите FROM=root@old TO=root@new' && exit 1)
	@infra/server/move.sh --from $(FROM) --to $(TO) $(ARGS)

server-status: ## Состояние контейнеров, задеплоенный коммит, бэкап (SERVER=user@host)
	@$(REMOTE) '$(DEPLOY) status'

server-deploy: ## Выкатить изменения из origin/main (только изменённые сервисы, по одному, с откатом)
	@$(REMOTE) '$(DEPLOY)'

server-deploy-all: ## Пересобрать и выкатить все сервисы
	@$(REMOTE) '$(DEPLOY) all'

server-deploy-svc: ## Выкатить конкретные сервисы: make server-deploy-svc S="order-service box-service"
	@test -n "$(S)" || (echo 'укажите S="order-service ..."' && exit 1)
	@$(REMOTE) '$(DEPLOY) $(S)'

server-rollback: ## Вернуть прошлый образ: make server-rollback S=order-service (или S=all)
	@test -n "$(S)" || (echo 'укажите S=<service|all>' && exit 1)
	@$(REMOTE) '$(DEPLOY) rollback $(S)'

server-logs: ## Логи сервиса: make server-logs S=order-service
	@test -n "$(S)" || (echo 'укажите S=<service>' && exit 1)
	@$(REMOTE) 'docker logs --tail 200 -f foodsave-$(S)'

server-backup: ## Бэкап прямо сейчас
	@$(REMOTE) 'systemctl start foodsave-backup.service && cat /var/backups/foodsave/LAST_STATUS'

server-restore-check: ## Проверить, что последний бэкап восстанавливается
	@$(REMOTE) '/usr/local/sbin/foodsave-restore-check.sh'
