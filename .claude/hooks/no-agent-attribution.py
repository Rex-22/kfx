#!/usr/bin/env python3
"""PreToolUse hook for Bash: refuses git commits that credit an AI agent."""
import json, os, re, sys

COMMIT = re.compile(r"\bgit\b[^\n;|&]*\b(commit|commit-tree|merge|rebase|cherry-pick|revert|am|interpret-trailers)\b")
AGENT = r"(claude|anthropic|copilot|codex|openai|chatgpt|gemini|cursor|devin|aider|\bagent\b|\[bot\])"
CREDIT = re.compile(
    rf"(co-?authored-by|signed-off-by|assisted-by|generated-by)\s*[:=][^\n]*{AGENT}"
    rf"|generated (with|by) \[?{AGENT}|claude-session\s*:",
    re.I,
)
MESSAGE_FILE = re.compile(r"(?:\s-F\s*|\s--file[=\s]\s*)(\"[^\"]+\"|'[^']+'|[^\s;|&]+)")

event = json.load(sys.stdin)
command = event.get("tool_input", {}).get("command", "")
if COMMIT.search(command):
    texts = [command]
    for name in MESSAGE_FILE.findall(command):
        path = os.path.join(event.get("cwd") or ".", os.path.expanduser(name.strip("\"'")))
        if os.path.isfile(path):
            with open(path, errors="replace") as file:
                texts.append(file.read())
    if any(CREDIT.search(text) for text in texts):
        print(json.dumps({"hookSpecificOutput": {
            "hookEventName": "PreToolUse",
            "permissionDecision": "deny",
            "permissionDecisionReason": "Commits in this repository must not credit an AI agent. "
            "Remove the attribution trailer from the message and commit again.",
        }}))
