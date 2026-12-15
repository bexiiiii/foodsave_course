#!/usr/bin/env python3
"""Builds two PDFs for the graduation-project course (needs Google Chrome):

  Project_Charter_FoodSave.pdf   - Practical task 1 (Week 1 charter)
  PA1_Report_FoodSave.pdf        - PA1: Problem Definition and Related Work

Run:  python3 build.py "Student Name"
"""
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
CHROME = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"

TITLE = "FoodSave: A Digital Platform for Discounted Food Sales and Food Waste Reduction"
REPO = "https://github.com/bexiiiii/foodsave_course"
CODE_REPO = "https://github.com/foodsave-kz/foodsave-backend"
BOARD = "https://github.com/bexiiiii/foodsave_course/issues (tasks T1–T12 as GitHub issues with priority, deadline and estimate)"
SNAPSHOT = "commit 883048b on branch main of the code repository, 8 December 2026"

CSS = """
@page { size: A4; margin: 11mm 17mm; }
* { box-sizing: border-box; }
body { font-family: "Times New Roman", Times, serif; font-size: 11.5pt; line-height: 1.42; color: #16202b; margin: 0; }
h1 { font-size: 19pt; line-height: 1.2; margin: 0 0 3pt; color: #0b3d6b; }
h2 { font-size: 13.5pt; margin: 15pt 0 5pt; color: #0b3d6b; border-bottom: 1.2pt solid #0b3d6b; padding-bottom: 2pt; break-after: avoid; }
h3 { font-size: 11pt; margin: 10pt 0 3pt; break-after: avoid; }
p { margin: 0 0 6pt; }
ul { margin: 0 0 6pt; padding-left: 15pt; }
li { margin-bottom: 2pt; }
.meta { color: #44515e; margin-bottom: 8pt; }
table { border-collapse: collapse; width: 100%; margin: 4pt 0 8pt; font-size: 10.5pt; line-height: 1.36; }
th { background: #0b3d6b; color: #fff; text-align: left; padding: 4pt 6pt; vertical-align: top; }
td { border: 0.6pt solid #b8c2cc; padding: 4pt 6pt; vertical-align: top; }
tr { break-inside: avoid; }
.note { background: #f2f6fa; border-left: 3pt solid #0b3d6b; padding: 5pt 8pt; margin: 6pt 0; }
.refs p { margin-bottom: 4pt; padding-left: 18pt; text-indent: -18pt; word-break: break-word; }
"""


def table(head, rows, widths=None):
    cols = ""
    if widths:
        cols = "<colgroup>" + "".join(f'<col style="width:{w}%">' for w in widths) + "</colgroup>"
    h = "".join(f"<th>{c}</th>" for c in head)
    b = "".join("<tr>" + "".join(f"<td>{c}</td>" for c in r) + "</tr>" for r in rows)
    return f"<table>{cols}<thead><tr>{h}</tr></thead><tbody>{b}</tbody></table>"


# ---------------------------------------------------------------- shared text

PROBLEM = """
<p><b>The problem.</b> Cafes, bakeries and restaurants cook food for the whole day. In the evening
some fresh food is not sold. The venue throws it away and loses money. At the same time many people
in the city want cheaper food, but they do not know which venue has unsold food today.</p>
<p><b>Why it is important.</b> In 2022 the world wasted 1.05 billion tonnes of food: 631 million
tonnes in households, 290 million tonnes in food service and 131 million tonnes in retail. It is
19&nbsp;% of the food available to consumers, about 79&nbsp;kg per person per year. Food loss and
waste give up to 10&nbsp;% of global greenhouse gas emissions [1]. In Kazakhstan 157.7 thousand
tonnes of food waste were collected as municipal waste in 2025 [7]. A local article says that a cafe
in Astana throws away up to 5&nbsp;kg of food a day on average, and this food could give the business
up to 300,000 tenge a month [6].</p>
<p><b>How it works now.</b> FoodSave already works in Astana in a simple way: venues post
"surprise boxes" in a Telegram channel, the customer reserves a box in Telegram, comes after 17:00
and pays in the venue [6]. This process has practical limits: the customer does not pay before, so
the venue does not know if the customer will come; stock is counted by hand, so one box can be
promised to two people; there is no search by distance and no statistics for the venue.</p>
<p><b>Problem and solution are different things.</b> The problem is unsold fresh food and lost
money. It exists without any software. The solution (below) is one possible way to reduce it.</p>
"""

AIM = """
<p><b>Aim.</b> To give venues in Kazakhstan a reliable online way to sell unsold fresh food with a
discount, with payment before pick-up, and to measure how it works compared with the current
Telegram process.</p>
<p><b>Objectives for this course.</b></p>
<ul>
<li><b>O1.</b> Move the venue app and the customer app from the old back end to the new back end
without losing orders.</li>
<li><b>O2.</b> Make ordering safe: one box cannot be sold twice and one payment cannot make two
orders.</li>
<li><b>O3.</b> Measure the baseline (current process) and the new platform with the same metrics.</li>
<li><b>O4.</b> Show that the platform is ready for real load and can be restored after a server
failure.</li>
</ul>
"""

STAKEHOLDERS = table(
    ["Who", "What they need"],
    [
        ["Customers (people in the city)", "Find a cheap box near them, pay in the app, take the food."],
        ["Venue staff (cafes, bakeries, restaurants)", "Publish boxes fast, see orders, give the order by code."],
        ["Venue owners", "Less thrown food, extra income, simple reports and payouts."],
        ["FoodSave team (admin, support)", "Control venues, orders, payments and customer questions."],
        ["Payment provider", "Correct payment requests and signed payment results."],
        ["Supervisor and course instructor", "Clear scope, evidence of progress, access to repository and board."],
    ],
    [34, 66],
)

SOLUTION = """
<p>FoodSave is a marketplace. A venue publishes a "box" with unsold food, a price and a pick-up
time. A customer sees boxes on a map, orders and pays in the app, then shows a code in the venue.
The system has a customer mobile app, a venue mobile app, web panels for venues and admins, and a
back end: an API gateway and 13 services (Java 21, Spring Boot) with PostgreSQL + PostGIS, Redis,
RabbitMQ, MinIO and Keycloak on one server in Docker.</p>
<p><b>How it addresses the problem.</b> Payment before pick-up removes the risk for the venue. Stock
in the database removes double promises. Search by distance shows the customer what is near today.
Order data gives the venue numbers about sold and unsold boxes.</p>
"""

SCOPE = table(
    ["In scope (this course)", "Out of scope"],
    [[
        "<ul><li>Migration of apps from the old back end to the new one (two-way sync, then switch).</li>"
        "<li>Safety of orders: lock for the last box, idempotency key with a unique index in the database.</li>"
        "<li>Measurement of the baseline and of the new platform.</li>"
        "<li>Load test and backup restore test after migration.</li></ul>",
        "<ul><li>Delivery by courier (pick-up only).</li>"
        "<li>New cities and new countries.</li>"
        "<li>Recommendations with machine learning.</li>"
        "<li>New design of mobile apps.</li>"
        "<li>Second server, Kubernetes, automatic failover.</li>"
        "<li>Measuring kilograms of saved food in households.</li></ul>",
    ]],
    [50, 50],
)

CONSTRAINTS = """
<p><b>Constraints.</b> 150 hours in ten weeks. One production server (8 vCPU, 16 GB RAM), no budget
for a second one. Real venues and customers use the system during migration, so we cannot stop it
for a long time. Payments go only through the local payment provider. The team is small.</p>
"""

MVP = """
<p>The MVP of this course is the full customer path on the <b>new</b> back end with real venues:</p>
<ul>
<li>venue publishes a box in the venue app;</li>
<li>customer finds the box by distance, orders and pays;</li>
<li>venue gets the order and gives it by code;</li>
<li>orders made in the old system during migration are visible in the new one and are not lost;</li>
<li>the four success criteria SC-1 … SC-4 below are checked with tests.</li>
</ul>
"""

SUCCESS = table(
    ["ID", "Metric", "Target", "How we check"],
    [
        ["SC-1", "Boxes sold twice", "0 when 100 customers buy the last box at the same time", "Automatic concurrency test"],
        ["SC-2", "Duplicate orders for one repeated request", "0, also when the Redis cache is empty", "Automatic test: same idempotency key sent twice"],
        ["SC-3", "Search response time (95th percentile)", "≤ 200 ms at 600 requests per second", "k6 load test on the production server"],
        ["SC-4", "Recovery after server failure", "Restore ≤ 40 min, data loss ≤ 6 hours", "Restore drill from the last backup on a clean server"],
        ["SC-5", "Orders lost during migration", "0 (every old-system order exists in the new system)", "Daily comparison of order lists in both databases"],
        ["SC-6", "Share of orders not picked up", "Lower than in the baseline (baseline value: unknown now, measured in week 3)", "Order statuses in the database vs. baseline records"],
    ],
    [7, 28, 33, 32],
)

STATUS = f"""
<p><b>Done before this course (prior work, not assessed).</b> Snapshot: {SNAPSHOT}; 335 commits
since 16 May 2026.</p>
<ul>
<li>Back end: API gateway and 13 services (auth, user, partner, box, order, payment, notification,
loyalty, file, support, analytics, admin, POS integration).</li>
<li>Search by distance, order with a lock in Redis, payment, outbox with message queue, login with
one-time code, rate limiting, circuit breaker.</li>
<li>Deployment on one production server with automatic backups four times a day.</li>
<li>Load test of search on 3 November 2026: 95th percentile 176 ms at 600 requests per second.</li>
<li>First part of the sync between the old and the new back end.</li>
</ul>
<p><b>To do in this course.</b> Finish the sync and switch the apps (O1); unique index for the
idempotency key and concurrency tests (O2); baseline measurement (O3); load test and restore drill
after migration (O4).</p>
"""

BOARD_ROWS = [
    ["T1", "Mark the prior-work snapshot, create the task board, start docs/ai-log.md", "High", "Week 1", "4"],
    ["T2", "Related work, baseline and technology choices (PA1 report)", "High", "Week 2", "10"],
    ["T3", "Measure the baseline: time to confirm an order, share of orders not picked up", "High", "Week 3", "10"],
    ["T4", "Unique index for the idempotency key in the orders table + tests", "High", "Week 3", "10"],
    ["T5", "Concurrency test: 100 customers, one box", "High", "Week 4", "10"],
    ["T6", "Finish two-way sync of boxes and orders between old and new back end", "High", "Week 5", "25"],
    ["T7", "Switch the venue app to the new back end (pilot venues)", "High", "Week 6", "20"],
    ["T8", "Switch the customer app to the new back end", "High", "Week 7", "20"],
    ["T9", "Load test after migration", "Medium", "Week 8", "10"],
    ["T10", "Backup restore drill on a clean server", "Medium", "Week 8", "6"],
    ["T11", "Fix problems found in the pilot", "Medium", "Week 9", "15"],
    ["T12", "Final measurements, comparison with the baseline, demo", "High", "Week 10", "10"],
]


def board(name):
    rows = [[r[0], r[1], name, r[2], r[3], r[4]] for r in BOARD_ROWS]
    rows.append(["", "<b>Total</b>", "", "", "", "<b>150</b>"])
    return table(["#", "Task", "Responsible", "Priority", "Deadline", "Hours"], rows, [6, 46, 18, 10, 11, 9])


def responsibilities(name):
    return f"""
<p>The work in this course is individual. <b>{name}</b> is responsible for all tasks in the task
board: back end, database, server, tests, measurements and reports. The graduation project team in
the approved topic application also includes Denis Shin; his work is not part of this course
submission.</p>
"""


AI_USE = """
<p><b>Tool:</b> Claude (Anthropic), used through Claude Code.</p>
<p><b>Purpose and affected parts:</b> draft and language check of all sections of this document;
search for sources and check of their titles, authors and numbers; layout of the PDF. The same tool
is used as a coding assistant in the project repository.</p>
<p><b>Verification:</b> the author checked every claim and every reference link. Numbers about the
project come from the repository and from our own tests. Key prompts are kept in
<code>docs/ai-log.md</code> in the repository.</p>
"""

REFS = """
<div class="refs">
<p>[1] UN News (2024). "With 783 million people going hungry, a fifth of all food goes to waste" —
summary of the UNEP Food Waste Index Report 2024 (UNEP and WRAP, 27 March 2024).
https://news.un.org/en/story/2024/03/1148036 ; report page:
https://www.unep.org/resources/publication/unep-food-waste-index-report-2024</p>
<p>[2] Lagorio, A., Mangano, G. (2024). Measuring the Effects of an Anti-Food-Waste Digital
Application from the Operators' Perspective in Urban Contexts. <i>Urban Science</i>, 8(2), 57.
https://doi.org/10.3390/urbansci8020057</p>
<p>[3] Balińska, A., Werenowska, A., Jaska, E. (2024). The importance of mobile applications in
reducing food waste – the example of the TooGoodToGo application. <i>Journal of Modern Science</i>,
56(2), 190–214. https://doi.org/10.13166/jms/188723</p>
<p>[4] Makov, T., Shepon, A., Krones, J., Gupta, C., Chertow, M. (2020). Social and environmental
analysis of food waste abatement via the peer-to-peer sharing economy. <i>Nature
Communications</i>, 11, 1156. https://doi.org/10.1038/s41467-020-14899-5</p>
<p>[5] Too Good To Go — product description, list of markets (as of March 2026) and company
figures. https://en.wikipedia.org/wiki/Too_Good_To_Go (secondary source; company site:
https://www.toogoodtogo.com)</p>
<p>[6] Rakhimova, A. (2026). "В Астане продают ресторанную еду со скидкой до 70% – как это
работает". Digital Business, 4 January 2026.
https://digitalbusiness.kz/2026-01-04/v-astane-prodayut-restorannuyu-edu-so-skidkoy-do-70-kak-eto-rabotaet/</p>
<p>[7] EnergyProm (2026). "Kazakhstan's Households Generated More Than Two Million Tonnes of Waste
and Garbage", 22 May 2026.
https://energyprom.kz/en/articles-en/kazakhstans-households-generated-more-than-two-million-tonnes-of-waste-and-garbage/</p>
<p>[8] Richards, M., Ford, N. (2020). <i>Fundamentals of Software Architecture</i> (1st ed.).
O'Reilly Media. Chapters 2, 4–5, 18.</p>
</div>
"""

# ---------------------------------------------------------------- PA1 only

CRITERIA = """
<p>We compare every source with the same six criteria:</p>
<ul>
<li><b>C1 Model</b> — who gives the food, who takes it, is there payment before pick-up.</li>
<li><b>C2 Effect on waste</b> — is the reduction of waste measured, and how.</li>
<li><b>C3 Value for the venue</b> — new customers, income, satisfaction.</li>
<li><b>C4 Customer needs</b> — why people use it and what they expect.</li>
<li><b>C5 Local fit</b> — does it work in Kazakhstan.</li>
<li><b>C6 Technical evidence</b> — published data about speed and reliability.</li>
</ul>
"""

MATRIX = table(
    ["Source / solution", "Common criteria / findings", "Strengths, limitations / evidence", "Relevance to the project"],
    [
        [
            "<b>S1. Too Good To Go</b> (product) and the study of its business users: Lagorio &amp; Mangano, 2024 [2], [5]",
            "C1: venues sell a \"surprise bag\" at about one third of the price; payment in the app; pick-up in a time window [5].<br>"
            "C2: unknown in [2] (kilograms not measured).<br>"
            "C3: 36 businesses in Turin; high satisfaction; the app brings new customers; effect on revenue is not high [2].<br>"
            "C5: 22 markets in March 2026, Kazakhstan is not in the list [5].<br>C6: unknown.",
            "<b>+</b> Model is proved at big scale: the company reports 135 million meals in 2024 [5].<br>"
            "<b>−</b> Study [2]: one city, 36 answers, data from a survey, not from sales. Company figures are not independent.",
            "Same model as FoodSave. Shows what venues expect: new customers more than big income. Not available for venues in Kazakhstan.",
        ],
        [
            "<b>S2. Consumer study of Too Good To Go</b>: Balińska, Werenowska &amp; Jaska, 2024 [3]",
            "C4: online survey, Generation Z in Poland, 174 users. People use the app to save money and not to waste food. Most important functions: free use and safe payment.<br>"
            "C2, C3, C6: unknown (not studied).",
            "<b>+</b> Direct data from users about motives and needed functions.<br>"
            "<b>−</b> Only young users, one country, self-reported answers; we could read only the abstract for numbers.",
            "Supports two decisions: the app is free for the customer, and payment safety is a main requirement (SC-2).",
        ],
        [
            "<b>S3. OLIO</b> (free food sharing between people): Makov et al., 2020 [4]",
            "C1: people give food for free to neighbours; no payment.<br>"
            "C2: measured with platform data: more than 170,000 listings in 19 months, 60&nbsp;% collected, about 91 tonnes of food, 87–156 t CO₂-eq saved in London.<br>"
            "C3: not applicable (no venues as sellers).<br>C6: unknown.",
            "<b>+</b> Real platform data, not a survey; clear method to count the effect.<br>"
            "<b>−</b> Authors assume that a collected listing is fully eaten; 40&nbsp;% of listings are not collected; no income for the giver.",
            "Gives the method for our metrics: count listed vs. collected items from platform data. Shows a limit that payment before pick-up can reduce.",
        ],
        [
            "<b>S4. Current FoodSave process in Astana</b> (Telegram channel, payment in the venue) [6]",
            "C1: venue posts boxes in Telegram; customer reserves in Telegram; pick-up after 17:00; payment in the venue.<br>"
            "C3: about 18 venues; discounts up to 70&nbsp;%.<br>C5: works in Astana now.<br>"
            "C2, C6 and share of orders not picked up: unknown (not recorded).",
            "<b>+</b> Real local venues and customers; no cost to start.<br>"
            "<b>−</b> No payment before pick-up; stock is counted by hand; no search by distance; no statistics. Evidence is one press article.",
            "This is the <b>baseline</b>. The new platform must be better than this process with the same venues.",
        ],
    ],
    [19, 33, 27, 21],
)

SYNTHESIS = """
<p><b>Which limits matter most.</b> (1) The model "venue sells a surprise box with a discount" is
proved in Europe [2], [5], but this service does not work in Kazakhstan [5]. (2) The local process
[6] has no payment before pick-up and no stock control, and it does not record results. (3) No
source gives technical evidence (C6): we found no published data about response time, double sales
or duplicate payments in such platforms. We do not call it a research gap; it is a practical limit:
a small team that builds such a platform must define and check these numbers itself.</p>
<p><b>Why our approach is justified.</b> We take the proved model (S1), the two customer
requirements from S2 (free app, safe payment), the measuring method from S3 (platform data, listed
vs. collected), and apply them to the local process S4. Our own contribution in this course is the
engineering part: safe orders, migration without lost orders, and measured results.</p>
"""

BASELINE = """
<p><b>Baseline: the current FoodSave process (S4)</b> — Telegram reservation and the old back end,
payment in the venue.</p>
<p><b>Why the comparison is fair.</b> The same city, the same venues, the same product (a box with
unsold food) and the same pick-up time. Only the way of ordering changes. Too Good To Go is not a
fair baseline: it does not work in Kazakhstan and we have no access to its data.</p>
<p><b>Metrics and evidence.</b> (a) Share of orders not picked up. (b) Boxes promised to two
customers. (c) Time from reservation to confirmed order. For the baseline we collect these numbers
in week 3 from the old database and from venue staff. For the new platform we take them from the
order database. Baseline values are unknown now, so we do not write results here.</p>
"""

STACK = table(
    ["Requirement", "Choice", "Alternatives", "Trade-off"],
    [
        ["Find boxes near the customer fast (SC-3)", "PostgreSQL + PostGIS with a geo index",
         "Elasticsearch; MongoDB geo queries",
         "One database for data and search: simple and consistent. Elasticsearch is fast but is one more big program on one 16 GB server, and its data can be old."],
        ["Payments and stock must be correct (SC-1, SC-2)", "Relational database with transactions; Redis lock for the last box",
         "Optimistic lock only; NoSQL database",
         "Transactions and unique indexes protect money. Redis lock adds one more component, but buyers wait in a line and do not get errors."],
        ["Other services must know about an order, also when the queue is down", "RabbitMQ + outbox table",
         "Apache Kafka; direct calls between services",
         "RabbitMQ needs less memory and is enough for our load. Kafka gives message history that we do not need. Direct calls break the order when one service is down."],
        ["Team knows the language; long life of the project", "Java 21 + Spring Boot",
         "Node.js (NestJS); Python (Django); Go",
         "Team skill is Java; strong typing and many ready libraries for security and payments. Cost: more memory per service and slower start than Go or Node.js."],
        ["Parts with different load and risk (payments, search)", "API gateway + 13 small services",
         "One modular application (monolith)",
         "A broken service does not stop the others (circuit breaker). Cost: harder deployment and testing for a small team. A monolith is simpler; we accept this cost because the services already exist as prior work."],
        ["Safe login without storing passwords in our code", "Keycloak (ready identity server, JWT tokens)",
         "Own login code; external cloud login service",
         "Ready and tested security. Cost: one more container and about 1 GB of memory. A cloud service costs money and keeps user data outside the country."],
        ["Low cost of hosting", "One server, Docker Compose",
         "Kubernetes cluster; cloud platform (PaaS)",
         "Cheap and simple. Cost: if the server breaks, the system is down until restore (SC-4). Kubernetes needs at least three servers."],
    ],
    [21, 20, 19, 40],
)


def page(title_line, sub, body):
    return f"""<!doctype html><html lang="en"><head><meta charset="utf-8"><title>{title_line}</title>
<style>{CSS}</style></head><body><h1>{title_line}</h1><div class="meta">{sub}</div>{body}</body></html>"""


def charter(name):
    sub = f"Practical task 1 · Graduation project · Student: {name} · Supervisor: Nursultan Khaimuldin"
    body = f"""
<h2>1. Project title</h2><p>{TITLE}</p>
<h2>2. Problem statement</h2>{PROBLEM}
<h2>3. Project aim and objectives</h2>{AIM}
<h2>4. Stakeholders</h2>{STAKEHOLDERS}
<h2>5. Proposed solution</h2>{SOLUTION}
<h2>6. Project scope</h2>{SCOPE}{CONSTRAINTS}
<h2>7. Minimum viable product (MVP)</h2>{MVP}
<h2>8. Success criteria</h2>{SUCCESS}
<h2>9. Current project status</h2>{STATUS}
<h2>10. Individual responsibilities</h2>{responsibilities(name)}
<h2>11. Initial task board</h2><p>Board: {BOARD}</p>{board(name)}
<h2>12. Repository link</h2><p>Course repository (public): {REPO} — reports and a copy of the code (8 December 2026, without server files).<br>Main code repository, full history (private; the instructor gets access by invitation): {CODE_REPO}</p>
<h2>AI Use Statement</h2>{AI_USE}
<h2>References</h2>{REFS}
"""
    return page("Project Charter — FoodSave", sub, body)


def pa1(name):
    sub = f"PA1. Problem Definition and Related Work · Student: {name} · Supervisor: Nursultan Khaimuldin · Individual work"
    body = f"""
<p><b>Project:</b> {TITLE}</p>
<h2>A. Problem definition and objectives</h2>
<h3>A.1 Problem, users and evidence</h3>{PROBLEM}
<h3>A.2 Stakeholders</h3>{STAKEHOLDERS}
<h3>A.3 Aim and objectives</h3>{AIM}
<h3>A.4 How the software addresses the problem</h3>{SOLUTION}
<h3>A.5 Constraints, prior work and course work</h3>{CONSTRAINTS}{STATUS}
<h2>B. Critical analysis of literature and existing solutions</h2>
<h3>B.1 Comparison criteria</h3>{CRITERIA}
<h3>B.2 Comparison matrix</h3>{MATRIX}
<p>"Unknown" means that the source gives no evidence for this criterion.</p>
<h3>B.3 Synthesis</h3>{SYNTHESIS}
<h3>B.4 Baseline</h3>{BASELINE}
<h3>B.5 Technology stack and trade-offs</h3>
<p>We follow Richards &amp; Ford [8]: first we name the architecture characteristics that the system
must support (Ch. 4–5), then we choose the architecture style (Ch. 18). For FoodSave the main
characteristics are: correct orders and payments (reliability), fast search (performance),
recovery after a failure (recoverability), security, and low cost. No style is the best for all of
them; every choice is a trade-off (Ch. 2). Microservices give fault isolation, but they cost more
to run and to test. A service-based style or a modular monolith is cheaper for a small team. We
keep the services because they already exist and work, and we reduce the cost: all services run
on one server and are deployed together.</p>
<p>The table compares each choice with the requirement and with real alternatives. The trade-offs
are maintainability, compatibility, performance, security, cost and team skills.</p>{STACK}
<h2>C. Scope and success criteria</h2>
<h3>C.1 Scope</h3>{SCOPE}
<h3>C.2 MVP for the 150-hour course</h3>{MVP}
<h3>C.3 Success criteria</h3>{SUCCESS}
<p>Targets are goals, not results. The only number measured before the course is the search time
in the prior load test (176 ms, 3 November 2026).</p>
<h2>D. Submission evidence</h2>
<p><b>Course repository (public):</b> {REPO} — reports and a copy of the code (8 December 2026, without server files).<br>
<b>Main code repository, full history (private; access for the instructor by invitation):</b> {CODE_REPO}<br>
<b>Task board:</b> {BOARD}<br>
<b>Prior-work snapshot:</b> {SNAPSHOT}. Only work after this snapshot is course work.<br>
<b>Development evidence:</b> issue history in the course repository; commit history in the main code repository.</p>
<h3>Contribution statement</h3>{responsibilities(name)}
<h3>Plan (task board)</h3>{board(name)}
<h2>AI Use Statement</h2>{AI_USE}
<h2>References</h2>{REFS}
"""
    return page("FoodSave — Problem Definition and Related Work", sub, body)


def main():
    name = sys.argv[1] if len(sys.argv) > 1 else "Student Name"
    for stem, html in (("Project_Charter_FoodSave", charter(name)), ("PA1_Report_FoodSave", pa1(name))):
        src = HERE / f"{stem}.html"
        src.write_text(html, encoding="utf8")
        pdf = HERE / f"{stem}.pdf"
        subprocess.run([CHROME, "--headless=new", "--disable-gpu", "--no-pdf-header-footer",
                        f"--print-to-pdf={pdf}", src.as_uri()], check=True, capture_output=True)
        print("ok", pdf.name, pdf.stat().st_size)


if __name__ == "__main__":
    main()
