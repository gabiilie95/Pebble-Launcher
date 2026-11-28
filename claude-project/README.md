# Harbor: Claude project files

Everything needed to start a Claude project for Harbor, in one folder.

| File | Use it for |
|---|---|
| `PROJECT_INSTRUCTIONS.md` | Paste its text into the project's **custom instructions**. |
| `PROJECT_NOTES.md` | Upload as **project knowledge**: goals, decisions, architecture, build setup, status and next steps. |
| `HARBOR_SYNC.md` | Upload as **project knowledge**: how to set up Firebase and how sync behaves for the user. |

Two related files stay where the tools need them, not in this folder:
- `CLAUDE.md` at the repo root, because Claude Code only loads it from there;
- `firebase/firestore.rules`, because `firebase/firebase.json` deploys it from that path.
