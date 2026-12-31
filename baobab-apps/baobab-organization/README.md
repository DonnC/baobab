# Organization

Units, unit types, responsibilities and who works where, for approvals, visibility and other apps. It is optional, like Task:
install it when an organization wants workflows to follow its structure (approvals by unit, line managers) or wants people
to see only their own unit's records.

## What it adds

| Document | What it is |
|---|---|
| **Unit Type** | A kind of unit: Company, Region, Branch, Department, Section, Team. Shipped as seed data; add your own. |
| **Responsibility** | Something a person holds in a unit: Manager, Head, Supervisor. **Held by one person** allows one regular and one acting holder per unit at a time. |
| **Organization Unit** | A unit, in a tree (List or Tree view in Desk). Its type shows as a badge and the tree has a **People** column (current assignments). Each People number opens the current assignments of that unit. The **People** button on a unit opens the current assignments of that unit and every unit below it, as an ordinary list you can filter, sort and export (clear the date filters to see history). To move a unit, change its parent. |
| **Assignment** | A person in a unit from a date, optionally with a responsibility, Reports To, Primary and Acting. Ending it (To Date) keeps the history. Assignment indexes unit, To and From together, so reading a unit's current people costs the same after years of history. |
| **Organization Settings** | Which responsibility means Manager and Head, which document types are limited to people's units, and which roles see every unit. |

Rules on every save: To Date after From Date; nobody reports to themselves; one primary assignment per person at a time;
one regular (and one acting) holder per unit for a responsibility held by one person. Unticked checkboxes are stored as
unticked, and two saves for the same person, or the same unit and responsibility, take turns, so two people saving at once
can't both pass. An ended assignment can't be transferred, so its history stays as it was.

**Records by unit:** System Managers and the roles under **See every unit** see everything; others see records of their
units (and units below, when the row says so); someone with no current unit sees none. Organization Settings refuses a
unit field that isn't a Link to Organization Unit. Mark the unit field of each type you limit this way as **Indexed**.
When Assignment itself is limited by unit, people can only assign others, or themselves, to units they already work with.

## Superiors

Workflows that ask for someone's superior use this app when it is installed. The first answer wins:

1. **Reports To** on the person's primary assignment.
2. The **Manager** of that unit (an acting manager first), not the person themselves.
3. The Manager of the nearest unit above that has one.
4. **Reports To** on their user record.

Each answer says how it was found ("Acting manager of the Finance department, a unit above").

## For workflows

| Name | Kind | Who |
|---|---|---|
| `organization.unit-manager` | Approvers (`rule`) | Manager of the request's unit, or of the nearest unit above |
| `organization.unit-head` | Approvers (`rule`) | Head of the request's unit, or of the nearest unit above |
| `organization.unit-holders:<responsibility>` | Approvers (`rule`) | Everyone holding the responsibility in the request's unit, or in the nearest unit above with holders, such as a review committee. Use with "how many" for 2 of 5 |
| `organization.unit-holder:<unit>/<Manager or Head>` | Approvers (`rule`) | The Manager or Head of one chosen unit, such as Finance at head office, whichever unit the request comes from. The editor lists group units |
| `organization.authority:<amount field>` | Approvers (`rule`) | From the request's unit upwards, the first people whose approval limit covers the amount |
| `organization.superior-level:<2–4>` | Approvers (`rule`) | The request owner's superior that many levels up |
| `organization.same-unit` | Limit on who can act | People assigned to the request's unit |
| `organization.unit-and-above` | Limit on who can act | People in the request's unit or a unit above it |

The request's unit is the field Organization Settings names for its type, or its only Link to Organization Unit.

**Approval limits.** A Responsibility has an **Approval Limit**, or **No Approval Limit** for any amount. An Assignment's
**Own Approval Limit** overrides its responsibility's for that one person. "Who may approve 50,000 for this unit" walks
from the unit upwards and stops at the first unit where someone's limit covers it, and says how it was found, such as
"Regional Manager of Northern Region, a unit above, whose approval limit of 100000 covers 50000".

Only people who may change Responsibilities can set an Own Approval Limit, and nobody can change the responsibility or
limit on their own assignment. Amounts have at most 18 whole digits and 6 decimals and can't be negative. Each step up
the line is one query, nearest unit first, with the amount in the query.

When someone who sees only some units asks and gets no answer, they're told nobody *they can see* qualifies: the answer
may be in a unit outside their view.

These answers are general: any app can ask them through `OrganizationDirectory` or REST, and workflows are one user of
them.

## Java and REST

`OrganizationDirectory` (Spring bean): `unitsOf(email)`, `people(unit, below, limit, offset)`, `holders(unit, responsibility)`,
`superiorOf(email)`, `superiorsOf(email, levels)` (nearest first, at most 10), `nearestHolders(unit, responsibility)`,
`authorityFor(unit, amount)`, `isIn(email, unit, below)`, `transfer(assignment, toUnit, from)`.

Over REST the answers follow the caller's own limits on Assignment: someone who sees only their units gets only those
people, and asking about a person they can't see returns 404.

| REST | Needs |
|---|---|
| `GET /api/organization/units-of?person=` | Read on Assignment |
| `GET /api/organization/people?unit=&below=&limit=&offset=` (pages of at most 200) | Read on Assignment |
| `GET /api/organization/holders?unit=&responsibility=` (at most 50) | Read on Assignment |
| `GET /api/organization/superior?person=` | Read on Assignment |
| `GET /api/organization/superiors?person=&levels=` (at most 10) | Read on Assignment |
| `GET /api/organization/nearest-holders?unit=&responsibility=` | Read on Assignment |
| `GET /api/organization/authority?unit=&amount=` | Read on Assignment |
| `GET /api/organization/is-in?person=&unit=&below=` | Read on Assignment |
| `POST /api/organization/transfer` `{"assignment","unit","from"}` | Write on Assignment |

**The assistant** can answer questions about the organization with the app's `ask_organization` tool (someone's units,
who works in a unit and below, holders and committees, superiors, who may approve an amount), following the same limits.
It browses the unit tree with the framework's `browse_tree` tool, which works for every tree.

Another app can filter its own records by unit with the framework's tree filter, for example
`new FilterCriterion("branch", SqlFilterOperator.DESCENDANT_OF_OR_SELF, regionId)`.

## Reports and printouts

The app ships these, as Report and Print Layout records you can change, copy or turn off in Desk:

| Name | Kind | What it shows |
|---|---|---|
| **People per unit** | Report | Each unit's people and assignments on a day, largest first |
| **Units without a head** | Report | Active units where nobody holds a responsibility that leads a unit (Manager, or one ticked **Leads the unit**) on a day |
| **Acting and temporary assignments** | Report | Who is acting, or holds an assignment with an end date, on a day: soonest to end first |
| **Who reports to whom** | Report | Each person's primary assignment and their superior, found as approvals find it (see [Superiors](#superiors)), with how |
| **Assignment letter** | Printout of an Assignment | The person, responsibility, unit, dates, Reports To and approval limit, with signature lines and a QR code of the reference |
| **Unit profile** | Printout of a unit | A design (blocks): the unit's details, its parent and a QR code, to change in the print builder |

Each report has an **On** date (today unless you choose) and a **Unit and below** filter. They are Java report
sources in `report/`, read through `Baobab.query`, so a person sees only the units and assignments they may read.
**Who reports to whom** looks up each person's superior, a few small reads a person; **Units without a head** reads
units 500 at a time. Both are fine for thousands of people and units.

## Sample data

`baobab app install organization --sample-data` loads **Example Bank**: 13 units (head office, two regions, branches and
sections), 15 people with `example.org` addresses who cannot sign in, and their assignments, including an acting branch
manager and an ended assignment.

## Where the code is

- Documents: `src/main/java/com/baobab/organization/document`
- Directory and settings: `src/main/java/com/baobab/organization/directory`
- Rules: `rules/AssignmentRules`; workflow helpers: `workflow/`; records by unit: `access/OrganizationRecordScope`
- REST: `api/OrganizationController`
- Seed and sample data: `src/main/resources/baobab/data`
- Tests: `src/test/java/com/baobab/organization`, against a real Baobab server with `@BaobabAppTest`
