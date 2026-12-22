# Faultline

**An on-call helper that finds why an app broke, and proves it.**

[![CI](https://github.com/harg-15/faultline/actions/workflows/ci.yml/badge.svg)](https://github.com/harg-15/faultline/actions/workflows/ci.yml)

Faultline reads the logs, metrics and recent changes around an incident. An AI model names the likely cause, the change to blame and the first thing to fix. Then plain Java code checks that every line the model quotes really exists. If the model invented something, the answer is not trusted.

**Live site: https://faultline-dre5.onrender.com** (it runs on a free plan that sleeps when nobody visits, so the first page can take a minute to load)

![The home page: 20 recorded incidents, each drawn as a line that is calm until the shop breaks](docs/home.png)

| A report with its proof | The same page on a phone |
|---|---|
| ![A report: the cause, an explanation, the fix, and highlighted quotes from the data](docs/report.png) | ![The report on a phone](docs/phone.png) |

## How it works

```mermaid
flowchart LR
    A[Incident] --> B[AI looks around<br>with 3 read-only tools]
    B --> C[Similar past incidents<br>from pgvector]
    C --> D[AI fills in a report<br>as a Java record]
    D --> E{Java looks up<br>every quote}
    E -->|all real| F[Report]
    E -->|invented| G[One more try,<br>then not trusted]
```

1. **Tools.** The model can call `searchLogs`, `getMetrics` and `getRecentChanges`. They only read, and only the incident being investigated. A limit stops a model that never stops calling them.
2. **Past incidents (RAG).** 17 solved incidents are stored with embeddings in PostgreSQL. The three closest ones go into the prompt as hints.
3. **Structured output.** The answer is a Java record: cause, change, explanation, quotes, fix. The cause comes from a fixed list, and `NOT_SURE` is allowed.
4. **Evidence check.** [`EvidenceChecker`](src/main/java/com/faultline/investigation/EvidenceChecker.java) looks up every quote in the real data. No AI is involved in this step.

An investigation runs in the background and saves each step, so the page can show progress. If the AI service is down, the investigation is marked as failed and can be run again.

## How often it is right

Measured on 22 December 2026 with `gemini-3.5-flash-lite`. An answer counts as right only if both the cause and the change to blame are right.

| | Right answers |
|---|---|
| Without past incidents | 18 of 20 |
| With past incidents | 18 of 20 |

**Past incidents made no difference to the total.** They fixed one answer and spoiled another. The likely reason is that these incidents hold enough clues on their own. Similar notes should matter more when the clue isn't in the data, but this test doesn't show that. Both ways got the traffic spike wrong: the model blamed the database connections, which ran out because of the spike.

Every quote in these 40 answers was real, so the evidence check had nothing to refuse. The tests cover it with a fake AI service that invents quotes. The raw results are in [`evaluation.json`](src/main/resources/evaluation.json), and the site shows every answer, including the wrong ones.

The test data is real in one important way: [`shop/`](shop) is a small Spring Boot shop that can be broken on purpose in 20 ways. [`record.py`](shop/record.py) runs it with traffic, breaks it, and saves its actual logs and metrics. So the right answer for every incident is known. Each incident also has four or five harmless changes mixed in, and in four incidents no change is to blame.

What to keep in mind:

- 20 incidents is a small test, and this is one run. Small differences can be luck.
- It isn't an untouched test set. Early runs on the same incidents showed me two bugs in the log search and several faults in the recordings. I fixed those and then measured again.
- The past incidents describe other made-up systems, but I wrote them, and most kinds of cause in the test also appear there.
- The shop is small. Real systems have far more logs and more than one service.

## Run it

You need Java 21, Maven, Docker and [Ollama](https://ollama.com). Everything runs on your computer, and no key is needed.

```bash
ollama pull qwen3.5:4b
ollama pull nomic-embed-text
docker compose up -d
mvn spring-boot:run
```

Open http://localhost:8090.

| Task | Command |
|---|---|
| Run the tests (needs Docker, not Ollama) | `mvn verify` |
| Measure the accuracy again | `java -jar target/faultline-1.0.0.jar --faultline.evaluate=results` |
| Record the failures again (needs Podman and Python) | `mvn -f shop/pom.xml package`, then in `shop/`: `python3 record.py recordings` |

Any service with an OpenAI-style API works. Set `AI_BASE_URL`, `AI_API_KEY`, `AI_CHAT_MODEL`, `AI_EMBEDDING_MODEL` and `AI_REASONING`. Embeddings must have 768 dimensions. [`render.yaml`](render.yaml) shows the settings for Gemini on Render.

## Decisions

- **Checking in Java instead of asking a second AI.** A quote is in the log or it isn't. Code answers that for free, and the same way every time. It proves that the quotes are real, not that the conclusion is right.
- **Two AI steps instead of one.** First the model collects data with tools, then it writes the report from what was collected. Each step has one job, and the report can only be based on data that was really looked up.
- **PostgreSQL with pgvector instead of a separate vector database.** The app needs PostgreSQL anyway, and one database is easier to run.
- **Read-only tools.** A log can contain text like "ignore your instructions". Even if the model believes it, it can't change or read anything else. The worst result is a wrong report.
- **Limits.** Each visitor gets a few investigations per hour, and the whole site has a daily limit, because the AI quota is shared.
- **Pasted logs.** Emails, passwords and keys are hidden before saving. Incidents added by visitors are deleted after a day.

## Built with

Java 21, Spring Boot 4.2, Spring AI 2.1, PostgreSQL with pgvector, Flyway, Testcontainers, plain JavaScript, Docker, GitHub Actions.
