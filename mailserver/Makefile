# Befehle im Ordner mailserver/
.PHONY: test dev-up dev-down dev-reset dev-status aufraeumen

test:
	sh tests/lauf.sh

dev-up:
	sh scripts/dev.sh up

dev-down:
	sh scripts/dev.sh down

dev-reset:
	sh scripts/dev.sh reset

dev-status:
	sh scripts/dev.sh status

# Entfernt alle Reste von Tests (Projekte openmail-test und openmail-test-dev). Die Dev-Instanz bleibt unberührt.
aufraeumen:
	-for p in openmail-test openmail-test-dev; do \
	  docker compose -p $$p --profile '*' down -v --remove-orphans; \
	done
