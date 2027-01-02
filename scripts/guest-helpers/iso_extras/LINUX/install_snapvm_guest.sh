#!/usr/bin/env bash
set -euo pipefail
echo "=== SnapVM Linux Guest Helper (Rural ERides / Bradley Callison) ==="
echo "Relay endpoint: http://10.0.2.2:18745"

mkdir -p "$HOME/.local/bin"
cat > "$HOME/.local/bin/snapvm-clip-pull" <<'EOF'
#!/usr/bin/env bash
curl -fsS http://10.0.2.2:18745/api/clipboard | python3 -c "import sys,json; print(json.load(sys.stdin).get('text',''), end='')"
EOF
chmod +x "$HOME/.local/bin/snapvm-clip-pull"

cat > "$HOME/.local/bin/snapvm-ask-ai" <<'EOF'
#!/usr/bin/env bash
PROMPT="${*:-How do I speed up Linux inside SnapVM?}"
PAYLOAD=$(python3 -c "import sys,json; print(json.dumps({'persona':'general','prompt':sys.argv[1]}))" "$PROMPT")
curl -fsS -X POST -H "Content-Type: application/json" -d "$PAYLOAD" http://10.0.2.2:18745/api/ai/chat | python3 -c "import sys,json; d=json.load(sys.stdin); print(f'[{d.get(\"provider\",\"ai\")}]\n{d.get(\"reply\",\"\")}')"
EOF
chmod +x "$HOME/.local/bin/snapvm-ask-ai"

if command -v apt-get >/dev/null 2>&1; then
  echo "Detected apt-based distro. Recommended packages: spice-vdagent xdotool curl python3"
fi
echo "Installed helpers: snapvm-clip-pull, snapvm-ask-ai in ~/.local/bin"
echo "Done."
