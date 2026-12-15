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
BOARD = "https://github.com/bexiiiii/foodsave_course/issues"
SNAPSHOT = "commit 883048b on branch main of the code repository, 8 December 2026"

CSS = """
@page { size: A4; margin: 24mm 27mm 22mm; @bottom-center { content: counter(page); font-family: Charter, Georgia, serif; font-size: 9.5pt; } }
* { box-sizing: border-box; }
body { font-family: Charter, Georgia, serif; font-size: 11pt; line-height: 1.45; color: #000; margin: 0; }
h1 { font-size: 19pt; line-height: 1.3; margin: 0 0 5pt; font-weight: bold; }
h2 { font-size: 14pt; line-height: 1.3; margin: 20pt 0 5pt; break-after: avoid; }
h3 { font-size: 11pt; line-height: 1.35; margin: 13pt 0 3pt; break-after: avoid; }
p { margin: 0 0 7pt; }
ul { margin: 0 0 7pt; padding-left: 16pt; }
li { margin-bottom: 2pt; }
.meta { margin-bottom: 12pt; font-size: 10pt; line-height: 1.45; }
.lead { margin: 0 0 4pt; }
table { border-collapse: collapse; width: 100%; margin: 6pt 0 10pt; font-size: 9.5pt; line-height: 1.38; border-top: 1pt solid #000; border-bottom: 1pt solid #000; }
th { text-align: left; font-weight: bold; padding: 4pt 8pt 4pt 0; vertical-align: bottom; border-bottom: 0.6pt solid #000; }
td { padding: 4pt 8pt 4pt 0; vertical-align: top; border-bottom: 0.3pt solid #000; }
tr:last-child td { border-bottom: none; }
th:last-child, td:last-child { padding-right: 0; }
table.num th:last-child, table.num td:last-child { text-align: right; font-variant-numeric: tabular-nums; }
td ul { margin: 0; padding-left: 13pt; }
tr { break-inside: avoid; }
.cap { font-size: 9.5pt; line-height: 1.4; margin: -4pt 0 10pt; }
code { font-family: Menlo, "Courier New", monospace; font-size: 9.5pt; }
.refs p { margin-bottom: 5pt; padding-left: 20pt; text-indent: -20pt; word-break: break-word; font-size: 10pt; line-height: 1.42; }
"""


def table(head, rows, widths=None, cls=""):
    cols = ""
    if widths:
        cols = "<colgroup>" + "".join(f'<col style="width:{w}%">' for w in widths) + "</colgroup>"
    h = "".join(f"<th>{c}</th>" for c in head)
    b = "".join("<tr>" + "".join(f"<td>{c}</td>" for c in r) + "</tr>" for r in rows)
    c = f' class="{cls}"' if cls else ""
    return f"<table{c}>{cols}<thead><tr>{h}</tr></thead><tbody>{b}</tbody></table>"


# ---------------------------------------------------------------- shared text

SUMMARY = """
<p class="lead">FoodSave moves the sale of unsold food in Astana from a Telegram channel, where
the customer pays in the venue, to an app, where the customer pays before pick-up. The four
sources in this report show three things. The model works in Europe. It is not available in
Kazakhstan. Nobody publishes technical numbers for it. So the baseline is our own current
process, and the work of this course is engineering: move real venues to the new back end without
losing an order, make a double sale and a double payment impossible, and measure the old and the
new process with the same metrics.</p>
"""

PROBLEM = """
<p>Cafes, bakeries and restaurants cook for the whole day. In the evening some fresh food is not
sold, so the venue throws it away and loses money. People nearby would buy this food cheaper, but
they do not know which venue has it today.</p>
<p>The scale is large. In 2022 the world wasted 1.05 billion tonnes of food: 631 million tonnes in
households, 290 million in food service and 131 million in retail. This is 19% of the food
available to consumers, about 79 kg per person per year, and food loss and waste give up to 10% of
global greenhouse gas emissions [1]. In Kazakhstan 157.7 thousand tonnes of food waste were
collected as municipal waste in 2025 [7]. A local article says that a cafe in Astana throws away
up to 5 kg of food a day, food that could bring the business up to 300,000 tenge a month [6].</p>
<p>FoodSave already works in Astana in a simple form. Venues post "surprise boxes" in a Telegram
channel, the customer reserves a box in Telegram, comes after 17:00 and pays in the venue [6]. The
venue does not know if this customer will come, because nothing is paid. Staff count the stock by
hand, so one box can be promised to two people. There is no search by distance, and the venue
gets no statistics.</p>
<p>The problem is unsold fresh food and lost money. It exists without any software. The platform
described below is one possible way to reduce it, not the problem itself.</p>
"""

AIM = """
<p>The aim is to give venues in Kazakhstan a reliable online way to sell unsold fresh food with a
discount and with payment before pick-up, and to measure how it works against the current
Telegram process. This course has four objectives:</p>
<ul>
<li>O1. Move the venue app and the customer app from the old back end to the new one without
losing orders.</li>
<li>O2. Make ordering safe: one box is never sold twice, one payment never makes two orders.</li>
<li>O3. Measure the baseline and the new platform with the same metrics.</li>
<li>O4. Show that the platform holds real load and can be restored after a server failure.</li>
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
        ["Supervisor and course instructor", "Clear scope, evidence of progress, access to repository and task list."],
    ],
    [38, 62],
)

SOLUTION = """
<p>FoodSave is a marketplace. A venue publishes a box with unsold food, a price and a pick-up
time. A customer sees boxes on a map, orders and pays in the app, then shows a code in the venue.
There is a customer mobile app, a venue mobile app, web panels for venues and admins, and a back
end: an API gateway and 13 services (Java 21, Spring Boot) with PostgreSQL + PostGIS, Redis,
RabbitMQ, MinIO and Keycloak, all on one server in Docker.</p>
<p>Each part answers one limit of the current process. Payment before pick-up removes the risk
that the customer does not come. Stock in the database removes double promises. Search by
distance shows what is near today. Order data gives the venue numbers about sold and unsold
boxes.</p>
"""

SCOPE = table(
    ["In scope (this course)", "Out of scope"],
    [[
        "<ul><li>Migration of apps from the old back end to the new one: two-way sync, then switch.</li>"
        "<li>Safe orders: lock for the last box, idempotency key with a unique index in the database.</li>"
        "<li>Measurement of the baseline and of the new platform.</li>"
        "<li>Load test and backup restore test after migration.</li></ul>",
        "<ul><li>Delivery by courier (pick-up only).</li>"
        "<li>New cities and new countries.</li>"
        "<li>Recommendations with machine learning.</li>"
        "<li>New design of mobile apps.</li>"
        "<li>Second server, Kubernetes, automatic failover.</li>"
        "<li>Kilograms of food saved in households.</li></ul>",
    ]],
    [52, 48],
)

CONSTRAINTS = """
<p>The course gives 150 hours in ten weeks. There is one production server (8 vCPU, 16 GB RAM)
and no budget for a second one. Real venues and customers use the system during migration, so it
cannot stop for a long time. Payments go only through the local payment provider.</p>
"""

MVP = """
<p>The MVP is the full customer path on the new back end with real venues. A venue publishes a
box in the venue app. A customer finds it by distance, orders and pays. The venue gets the order
and gives it by code. Orders made in the old system during migration are visible in the new one.
Criteria SC-1 to SC-4 below are checked with tests.</p>
"""

SUCCESS = table(
    ["ID", "Metric", "Target", "How we check", "Now"],
    [
        ["SC-1", "Boxes sold twice", "0 when 100 customers buy the last box at the same moment", "Automatic concurrency test", "Not tested"],
        ["SC-2", "Duplicate orders for one repeated request", "0, also when the Redis cache is empty", "Automatic test: same idempotency key sent twice", "Not met: the key is only in Redis"],
        ["SC-3", "Search response time, 95th percentile", "200 ms or less at 600 requests per second", "k6 load test on the production server", "Measured: 176 ms on 3 Nov 2026, before migration"],
        ["SC-4", "Recovery after server failure", "Restore in 40 min or less, data loss 6 hours or less", "Restore drill from the last backup on a clean server", "Not tested as a drill"],
        ["SC-5", "Orders lost during migration", "0: every old-system order exists in the new system", "Daily comparison of order lists in both databases", "Not measured"],
        ["SC-6", "Share of orders not picked up", "Lower than in the baseline", "Order statuses in the database against baseline records", "Unknown: baseline measured in week 3"],
    ],
    [7, 20, 26, 25, 22],
)

STATUS = f"""
<p>Everything below was done before this course and is not assessed. The snapshot is
{SNAPSHOT}; the code repository has 335 commits since 16 May 2026.</p>
<ul>
<li>Back end: API gateway and 13 services (auth, user, partner, box, order, payment, notification,
loyalty, file, support, analytics, admin, POS integration).</li>
<li>Search by distance, order with a lock in Redis, payment, outbox with a message queue, login
with a one-time code, rate limiting, circuit breaker.</li>
<li>Deployment on one production server with automatic backups four times a day.</li>
<li>Load test of search on 3 November 2026: 95th percentile 176 ms at 600 requests per second.</li>
<li>First part of the sync between the old and the new back end.</li>
</ul>
<p>The course work starts from this point: finish the sync and switch the apps (O1), add the
unique index for the idempotency key and the concurrency tests (O2), measure the baseline (O3),
repeat the load test and run a restore drill after migration (O4).</p>
"""

BOARD_ROWS = [
    ["T1", "Mark the prior-work snapshot, create the task list, start docs/ai-log.md", "High", "Week 1", "4"],
    ["T2", "Related work, baseline and technology choices (PA1 report)", "High", "Week 2", "10"],
    ["T3", "Measure the baseline: time to confirm an order, share of orders not picked up", "High", "Week 3", "10"],
    ["T4", "Unique index for the idempotency key in the orders table, with tests", "High", "Week 3", "10"],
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
    rows = [[r[0], r[1], r[2], r[3], r[4]] for r in BOARD_ROWS]
    rows.append(["", "Total", "", "", "150"])
    return (table(["#", "Task", "Priority", "Deadline", "Hours"], rows, [6, 60, 12, 13, 9], "num")
            + f'<p class="cap">All tasks: {name}. The same tasks are GitHub issues 1-12 in the course repository.</p>')


def responsibilities(name):
    return f"""
<p>The work in this course is individual. {name} does all tasks in the task list: back end,
database, server, tests, measurements and reports. The graduation project team in the approved
topic application also includes Denis Shin; his work is not part of this submission.</p>
"""


AI_USE = """
<p>Tool: Claude (Anthropic), used through Claude Code. It was used to draft and check the language
of all sections, to search for sources and check their titles, authors and numbers, and to lay
out the PDF. The same tool is used as a coding assistant in the project repository.</p>
<p>The author checked every claim and every reference link. Numbers about the project come from
the repository and from our own tests. Key prompts are kept in <code>docs/ai-log.md</code>.</p>
"""

REFS = """
<div class="refs">
<p>[1] UN News (2024). "With 783 million people going hungry, a fifth of all food goes to waste".
Summary of the UNEP Food Waste Index Report 2024 (UNEP and WRAP, 27 March 2024).
https://news.un.org/en/story/2024/03/1148036 ; report page:
https://www.unep.org/resources/publication/unep-food-waste-index-report-2024</p>
<p>[2] Lagorio, A., Mangano, G. (2024). Measuring the Effects of an Anti-Food-Waste Digital
Application from the Operators' Perspective in Urban Contexts. <i>Urban Science</i>, 8(2), 57.
https://doi.org/10.3390/urbansci8020057</p>
<p>[3] Balińska, A., Werenowska, A., Jaska, E. (2024). The importance of mobile applications in
reducing food waste - the example of the TooGoodToGo application. <i>Journal of Modern Science</i>,
56(2), 190-214. https://doi.org/10.13166/jms/188723</p>
<p>[4] Makov, T., Shepon, A., Krones, J., Gupta, C., Chertow, M. (2020). Social and environmental
analysis of food waste abatement via the peer-to-peer sharing economy. <i>Nature
Communications</i>, 11, 1156. https://doi.org/10.1038/s41467-020-14899-5</p>
<p>[5] Too Good To Go: product description, list of markets (as of March 2026) and company
figures. https://en.wikipedia.org/wiki/Too_Good_To_Go (secondary source; company site:
https://www.toogoodtogo.com)</p>
<p>[6] Rakhimova, A. (2026). "В Астане продают ресторанную еду со скидкой до 70% - как это
работает". Digital Business, 4 January 2026.
https://digitalbusiness.kz/2026-01-04/v-astane-prodayut-restorannuyu-edu-so-skidkoy-do-70-kak-eto-rabotaet/</p>
<p>[7] EnergyProm (2026). "Kazakhstan's Households Generated More Than Two Million Tonnes of Waste
and Garbage", 22 May 2026.
https://energyprom.kz/en/articles-en/kazakhstans-households-generated-more-than-two-million-tonnes-of-waste-and-garbage/</p>
<p>[8] Richards, M., Ford, N. (2020). <i>Fundamentals of Software Architecture</i> (1st ed.).
O'Reilly Media. Chapters 2, 4-5, 18.</p>
</div>
"""

# ---------------------------------------------------------------- PA1 only

CRITERIA = """
<p>Every source is compared with the same six criteria, fixed before the analysis:</p>
<ul>
<li>C1 Model: who gives the food, who takes it, is there payment before pick-up.</li>
<li>C2 Effect on waste: is the reduction measured, and how.</li>
<li>C3 Value for the venue: new customers, income, satisfaction.</li>
<li>C4 Customer needs: why people use it and what they expect.</li>
<li>C5 Local fit: does it work in Kazakhstan.</li>
<li>C6 Technical evidence: published data about speed and reliability.</li>
</ul>
"""

MATRIX = table(
    ["Source / solution", "Common criteria / findings", "Strengths, limitations / evidence", "Relevance to the project"],
    [
        [
            "S1. Too Good To Go (product) and the study of its business users: Lagorio &amp; Mangano, 2024 [2], [5]",
            "C1: venues sell a \"surprise bag\" at about one third of the price; payment in the app; pick-up in a time window [5].<br>"
            "C2: unknown in [2], kilograms are not measured.<br>"
            "C3: 36 businesses in Turin; high satisfaction; the app brings new customers; the effect on revenue is not high [2].<br>"
            "C5: 22 markets in March 2026, Kazakhstan is not in the list [5].<br>C6: unknown.",
            "Strength: the model is proved at scale, the company reports 135 million meals in 2024 [5].<br>"
            "Limitation: study [2] covers one city and 36 answers, and uses a survey, not sales data. Company figures are not independent.",
            "Same model as FoodSave. Venues expect new customers more than big income. Not available to venues in Kazakhstan.",
        ],
        [
            "S2. Consumer study of Too Good To Go: Balińska, Werenowska &amp; Jaska, 2024 [3]",
            "C4: online survey of Generation Z in Poland, 174 users. People use the app to save money and not to waste food. The most important functions are free use and safe payment.<br>"
            "C2, C3, C6: unknown, not studied.",
            "Strength: direct data from users about motives and needed functions.<br>"
            "Limitation: only young users, one country, self-reported answers. We could read only the abstract, so we have no percentages.",
            "Supports two decisions: the app is free for the customer, and safe payment is a main requirement (SC-2).",
        ],
        [
            "S3. OLIO, free food sharing between people: Makov et al., 2020 [4]",
            "C1: people give food to neighbours for free; no payment.<br>"
            "C2: measured with platform data. More than 170,000 listings in 19 months, 60% collected, about 91 tonnes of food, 87-156 t CO<sub>2</sub>-eq saved in London.<br>"
            "C3: not applicable, venues are not sellers.<br>C6: unknown.",
            "Strength: real platform data instead of a survey, and a clear method to count the effect.<br>"
            "Limitation: the authors assume that a collected listing is fully eaten; 40% of listings are not collected; the giver gets no income.",
            "Gives the method for our metrics: count listed against collected items from platform data. Shows a limit that payment before pick-up can reduce.",
        ],
        [
            "S4. Current FoodSave process in Astana: Telegram channel, payment in the venue [6]",
            "C1: the venue posts boxes in Telegram; the customer reserves in Telegram; pick-up after 17:00; payment in the venue.<br>"
            "C3: about 18 venues; discounts up to 70%.<br>C5: works in Astana now.<br>"
            "C2, C6 and the share of orders not picked up: unknown, not recorded.",
            "Strength: real local venues and customers, no cost to start.<br>"
            "Limitation: no payment before pick-up, stock counted by hand, no search by distance, no statistics. The evidence is one press article.",
            "This is the baseline. The new platform must beat this process with the same venues.",
        ],
    ],
    [19, 33, 28, 20],
)

SYNTHESIS = """
<p>Three limits matter most. First, the model "a venue sells a surprise box with a discount" is
proved in Europe [2], [5], but the service does not work in Kazakhstan [5]. Second, the local
process [6] has no payment before pick-up and no stock control, and it records no results. Third,
no source gives technical evidence (C6): we found no published data about response time, double
sales or duplicate payments in such platforms. We do not call the third point a research gap. It
is a practical limit: a small team that builds such a platform has to define and check these
numbers itself.</p>
<p>This justifies the approach. We take the proved model from S1 and the two customer
requirements from S2, a free app and safe payment. We take the measuring method from S3: platform
data, listed against collected. We apply all three to the local process S4. Our own contribution
in this course is the engineering part: safe orders, migration without lost orders, and measured
results.</p>
"""

BASELINE = """
<p>The baseline is the current FoodSave process (S4): reservation in Telegram, the old back end,
payment in the venue. The comparison is fair because the city, the venues, the product and the
pick-up time stay the same, and only the way of ordering changes. Too Good To Go would not be a
fair baseline: it does not work in Kazakhstan and we have no access to its data.</p>
<p>We compare three numbers: the share of orders not picked up, the number of boxes promised to
two customers, and the time from reservation to confirmed order. For the baseline we collect them
in week 3 from the old database and from venue staff. For the new platform they come from the
order database. The baseline values are unknown today, so this report gives no results.</p>
"""

STACK_INTRO = """
<p>Richards &amp; Ford [8] advise to name the architecture characteristics first (Ch. 4-5) and to
choose the style after that (Ch. 18). For FoodSave the characteristics are correct orders and
payments, fast search, recovery after a failure, security and low cost. No style is the best for
all five; every choice is a trade-off (Ch. 2). Microservices isolate a failure, but they cost more
to run and to test, and a service-based style or a modular monolith would be cheaper for a small
team. We keep the services because they already exist and work. To cut the cost, all of them run
on one server and are deployed together.</p>
"""

STACK = table(
    ["Requirement", "Choice", "Alternatives", "Trade-off"],
    [
        ["Find boxes near the customer fast (SC-3)", "PostgreSQL + PostGIS with a geo index",
         "Elasticsearch; MongoDB geo queries",
         "One database for data and search is simple and consistent. Elasticsearch is fast, but it is one more big program on a 16 GB server, and its data can be old."],
        ["Payments and stock must be correct (SC-1, SC-2)", "Relational database with transactions; Redis lock for the last box",
         "Optimistic lock only; NoSQL database",
         "Transactions and unique indexes protect money. The Redis lock is one more component, but buyers wait in a line and do not get errors."],
        ["Other services learn about an order even when the queue is down", "RabbitMQ + outbox table",
         "Apache Kafka; direct calls between services",
         "RabbitMQ needs less memory and is enough for our load. Kafka keeps message history that we do not need. Direct calls break the order when one service is down."],
        ["Team skill; long life of the project", "Java 21 + Spring Boot",
         "Node.js (NestJS); Python (Django); Go",
         "The team knows Java, and it has ready libraries for security and payments. The cost is more memory per service and a slower start than Go or Node.js."],
        ["Parts with different load and risk (payments, search)", "API gateway + 13 small services",
         "One modular application (monolith)",
         "A broken service does not stop the others. Deployment and testing are harder for a small team. A monolith is simpler; we accept the cost because the services exist as prior work."],
        ["Login without passwords in our own code", "Keycloak (identity server, JWT tokens)",
         "Own login code; external cloud login service",
         "Tested security out of the box, for one more container and about 1 GB of memory. A cloud service costs money and keeps user data outside the country."],
        ["Low cost of hosting", "One server, Docker Compose",
         "Kubernetes cluster; cloud platform (PaaS)",
         "Cheap and simple. If the server breaks, the system is down until restore (SC-4). Kubernetes needs at least three servers."],
    ],
    [21, 20, 19, 40],
)


def page(title_line, sub, body):
    return f"""<!doctype html><html lang="en"><head><meta charset="utf-8"><title>{title_line}</title>
<style>{CSS}</style></head><body><h1>{title_line}</h1><div class="meta">{sub}</div>{body}</body></html>"""


def charter(name):
    sub = f"Practical task 1, graduation project<br>Student: {name}<br>Supervisor: Nursultan Khaimuldin"
    body = f"""
<h2>1. Project title</h2><p>{TITLE}</p>
<h2>2. Problem statement</h2>{PROBLEM}
<h2>3. Project aim and objectives</h2>{AIM}
<h2>4. Stakeholders</h2>{STAKEHOLDERS}
<h2>5. Proposed solution</h2>{SOLUTION}
<h2>6. Project scope</h2>{SCOPE}{CONSTRAINTS}
<h2>7. Minimum viable product (MVP)</h2>{MVP}
<h2>8. Success criteria</h2>{SUCCESS}
<p class="cap">The column "Now" separates measured values from targets. Only SC-3 has a measured value.</p>
<h2>9. Current project status</h2>{STATUS}
<h2>10. Individual responsibilities</h2>{responsibilities(name)}
<h2>11. Initial task board</h2><p>Task list: {BOARD}</p>{board(name)}
<h2>12. Repository link</h2>
<p>Course repository (public): {REPO}. It holds the reports and a copy of the code of 8 December
2026 without server files.<br>Main code repository with the full history (private, access for
the instructor by invitation): {CODE_REPO}</p>
<h2>AI use statement</h2>{AI_USE}
<h2>References</h2>{REFS}
"""
    return page("Project charter: FoodSave", sub, body)


def pa1(name):
    sub = (f"PA1. Problem Definition and Related Work<br>Project: {TITLE}<br>"
           f"Student: {name} (individual work)<br>Supervisor: Nursultan Khaimuldin")
    body = f"""
{SUMMARY}
<h2>A. Problem definition and objectives</h2>
<h3>A.1 Problem: venues throw away fresh food that people nearby would buy</h3>{PROBLEM}
<h3>A.2 Stakeholders</h3>{STAKEHOLDERS}
<h3>A.3 Aim and objectives</h3>{AIM}
<h3>A.4 Solution: paid orders in an app replace reservation in Telegram</h3>{SOLUTION}
<h3>A.5 Constraints, prior work and course work</h3>{CONSTRAINTS}{STATUS}
<h2>B. Critical analysis of literature and existing solutions</h2>
<h3>B.1 Comparison criteria</h3>{CRITERIA}
<h3>B.2 Comparison matrix</h3>{MATRIX}
<p class="cap">Table 1. Four sources against six criteria. "Unknown" means that the source gives no
evidence for the criterion.</p>
<h3>B.3 Synthesis: the model is proved, but not in Kazakhstan and not with technical numbers</h3>{SYNTHESIS}
<h3>B.4 Baseline: the current Telegram process</h3>{BASELINE}
<h3>B.5 Technology stack: each choice against a real alternative</h3>{STACK_INTRO}{STACK}
<p class="cap">Table 2. Technology choices, alternatives and trade-offs.</p>
<h2>C. Scope and success criteria</h2>
<h3>C.1 Scope and constraints</h3>{SCOPE}{CONSTRAINTS}
<h3>C.2 MVP for the 150-hour course</h3>{MVP}
<h3>C.3 Success criteria</h3>{SUCCESS}
<p class="cap">Table 3. Success criteria. The column "Now" separates measured values from targets:
only SC-3 has a measured value, and it was measured before the course.</p>
<h2>D. Submission evidence</h2>
<p>Course repository (public): {REPO}. It holds the reports and a copy of the code of 8 December
2026 without server files.<br>
Main code repository with the full history (private, access for the instructor by invitation):
{CODE_REPO}<br>
Task list: {BOARD}<br>
Prior-work snapshot: {SNAPSHOT}. Only work after it is course work.<br>
Development evidence: issue history in the course repository, commit history in the main code
repository.</p>
<h3>Contribution statement</h3>{responsibilities(name)}
<h3>Plan for ten weeks</h3>{board(name)}
<h2>AI use statement</h2>{AI_USE}
<h2>References</h2>{REFS}
"""
    return page("FoodSave: problem definition and related work", sub, body)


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
