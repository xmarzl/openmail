# Prüfaufbau M2a und Bridge. Siehe pruefaufbau/CLAUDE.md und mailbridge-apple/CLAUDE.md.
.PHONY: test test-bridge test-bridge-programme pruefen aufraeumen

# Rust liegt nicht immer im PATH.
CARGO ?= $(shell command -v cargo 2>/dev/null || echo $(HOME)/.cargo/bin/cargo)

# Startet den Test-Server im Container, führt die Tests aus und entfernt die Container immer.
test:
	sh pruefaufbau/lauf.sh

# Baut die Bridge, startet den Test-Server und prüft die Bridge mit Python imaplib und smtplib:
# Lesen, Senden, Sperre (test_bridge) und alle IMAP-Befehle für echte Mail-Programme (test_bridge_imap).
test-bridge:
	"$(CARGO)" build --locked -p mailbridge-apple
	PA_TESTS="test_bridge test_bridge_imap" PA_BRIDGE_BIN="$(CURDIR)/target/debug/mailbridge" sh pruefaufbau/lauf.sh

# Wie test-bridge, aber mit fertigen IMAP-Programmen als Client: mbsync (isync) und curl müssen installiert sein.
test-bridge-programme:
	"$(CARGO)" build --locked -p mailbridge-apple
	PA_TESTS=test_bridge_programme PA_BRIDGE_BIN="$(CURDIR)/target/debug/mailbridge" sh pruefaufbau/lauf.sh

# Unit-Tests und Clippy ohne Server.
pruefen:
	"$(CARGO)" test --workspace --locked
	"$(CARGO)" clippy --workspace --all-targets --locked -- -D warnings

# Notfall: Container, Volumes und Netz des Prüfaufbaus entfernen.
aufraeumen:
	PA_ADMIN_PW=x docker compose -f pruefaufbau/compose.yml --profile '*' down -v --remove-orphans
