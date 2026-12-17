# Prüfaufbau M2a und Bridge-Kern M2b. Siehe pruefaufbau/CLAUDE.md und mailbridge-apple/CLAUDE.md.
.PHONY: test test-bridge aufraeumen

# Rust liegt nicht im PATH.
CARGO ?= $(HOME)/.cargo/bin/cargo

# Startet den Test-Server im Container, führt die Tests aus und entfernt die Container immer.
test:
	sh pruefaufbau/lauf.sh

# Baut die Bridge, startet den Test-Server und prüft Lesen, Senden und Sperre über die Bridge.
test-bridge:
	"$(CARGO)" build --locked -p mailbridge-apple
	PA_TESTS=test_bridge PA_BRIDGE_BIN="$(CURDIR)/target/debug/mailbridge" sh pruefaufbau/lauf.sh

# Notfall: Container, Volumes und Netz des Prüfaufbaus entfernen.
aufraeumen:
	PA_ADMIN_PW=x docker compose -f pruefaufbau/compose.yml --profile '*' down -v --remove-orphans
