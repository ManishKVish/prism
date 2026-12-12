# Document index

Start here, then read the two design documents.

| Document | What it answers |
| --- | --- |
| [`WALKTHROUGH.md`](WALKTHROUGH.md) | How to explain the project and run a short chat demo |
| [`HLD.md`](HLD.md) | What the system does, its parts, its deployment, its limits |
| [`LLD.md`](LLD.md) | Classes, request order, algorithms, tables, endpoints, settings |
| [`architecture.md`](architecture.md) | Short diagram-first view of the request path |
| [`API_CONTRACT.md`](API_CONTRACT.md) | Required API behaviour: endpoints, headers, error codes |
| [`DATA_MODEL.md`](DATA_MODEL.md) | Required entities and correctness rules |
| [`IMPLEMENTATION_GUIDE.md`](IMPLEMENTATION_GUIDE.md) | How the work was planned and built step by step |
| [`VERIFICATION.md`](VERIFICATION.md) | Measured smoke, load, routing and failover results |
| [`DEPLOY_VPS.md`](DEPLOY_VPS.md) | Server steps, settings, backups, failure table |
| [`DEMO.md`](DEMO.md) | How to run the demo, including the live OpenRouter path |
| [`CACHE_THRESHOLD_REPORT.md`](CACHE_THRESHOLD_REPORT.md) | Why the embedding threshold is not safe at 0.79 |
| [`EVALUATION_GUIDE.md`](EVALUATION_GUIDE.md) | How the project is marked against the pack |
| [`capstone-pack.md`](capstone-pack.md) | The original task pack |

Also useful: `deploy/PACKAGE-README.md`, which becomes `START-HERE.md` inside
`prism-deploy.zip`.

## Reading order

1. Showing the project to someone: `WALKTHROUGH.md`.
2. New to the project: `HLD.md`, then `DEPLOY_VPS.md`.
2. Changing the gateway: `LLD.md`, then `API_CONTRACT.md`.
3. Checking a claim about cost or throughput: `VERIFICATION.md`.
4. Reviewing the cache: `LLD.md` section 4.3, then `CACHE_THRESHOLD_REPORT.md`.
