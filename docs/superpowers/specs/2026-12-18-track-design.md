# Track: reminder cards and monthly spending

Date: 2026-12-18. Status: awaiting approval.

## Why

The Loans tab only fits EMIs. Most of the owner's recurring money is not an EMI: a Metro card with a fare that changes day to day, a monthly train pass that runs out, money owed to someone by a date. The owner wants one place that reminds them of all of these and, just as much, shows how much they spend each month so they can control it ("If I get how much I spend each month, I can control").

## Goals

- Rename the Loans tab to **Track**. Its content is a list of cards; each card has a category.
- Four categories: **Loan** (today's EMI loan), **Balance** (a prepaid card like the Metro card), **Pass** (something that expires and is renewed, like a monthly train pass), **Pay** (pay a person or a bill by a date).
- A quick **Spent** entry for one-off expenses: amount plus an optional note.
- A monthly spending total, with a per-card breakdown and the list of entries behind it; past months can be browsed.
- Everything that changes money (fares, recharges, EMIs, renewals, payments, quick expenses) is recorded in one money log. Balances and totals are derived from it, so they always agree and a wrong entry can be deleted cleanly.
- The UI must feel premium: it extends the existing design language (true black, bento tiles, Schibsted Grotesk text, dot-matrix numbers, critically damped springs, press-scale feedback, haptics on commit) and every action is one or two taps with undo.

## Non-goals

- Budgets, spending categories, charts beyond the monthly total and its breakdown.
- Bank or SMS import, any network access, any new permission beyond the notification permission the app already asks for.
- Shared cards between people.

## Anti-goals (a failure even if it works)

- Losing or altering any existing loan or its paid months during the move.
- A balance and the monthly total that disagree.
- Notification text that shows names or amounts on the lock screen.
- Daily notifications the owner cannot tune or switch off per card.
- Anything that makes the app feel slower or heavier than today.

## Constraints

- Offline only. No INTERNET permission. Same encryption as loans today: the track data lives in a Keystore-sealed file that is readable while the vault is locked (so the 09:00 alarm and notification buttons work without unlocking), and a copy goes inside the encrypted vault so backups and restores carry it.
- minSdk 28. Compose foundation and ui only (no Material). Existing house components: `Tile`, `Chip`, `Button`, `Field`, `T`, `Num`, `Gap`, `Sheet`, `Toast` with an action, `press`, `Logo`.
- Android shows at most 3 action buttons on a notification.
- The owner's phone has limited resources: no polling, no wake locks, alarms stay inexact like today's 09:00 tick.
- Amounts are stored in paise (Long), as loans already do.

## Approaches considered

1. **Cards plus one money log (chosen).** One card type with a category; every money movement is a log entry (amount, date, optional card, optional month it settles). Balances, paid months and monthly totals are computed from the log. Trade-off: a one-time migration of existing loans.
2. **Separate models per category.** Loans untouched; new types for balance, pass, pay and expense. No migration, but four sets of storage, screens and reminder code, and the monthly total must gather from four places, so totals can drift from balances.
3. **Cards that keep running totals.** Each card stores its balance and month spend. Simplest to render, but no history: a wrong tap cannot be traced or undone, and past months cannot be compared.

The owner picked 1 because only a log gives real history, safe deletes and totals that always match.

## Decided by the owner

- Tab name: **Track**.
- Spending scope: money logged on cards plus one-off quick expenses (option 2). No full expense tracker.
- Balance card fares are logged by a **daily notification** that asks "Metro today?" with fare buttons; the fare options are set by the owner per card, not hard-coded.
- **Pass** and **Pay** cards each have a "repeats monthly" switch.
- Build on approach 1.

## Design

### Data

- **Card**: id, category, name, created time, plus category fields:
  - Loan: everything today's `Loan` has (lender, loan kind, EMI, due day, end month).
  - Balance: fare options (1 or 2 amounts, owner-set), ask time (default 21:00), ask days (default Monday to Friday), low-balance threshold in rides (default 2).
  - Pass: renewal amount, end date, repeats monthly, remind days before (default 3).
  - Pay: payee, amount, due date, repeats monthly.
- **Entry** (the money log): id, amount in paise, date, kind, optional card id, optional settled month, optional note.
  - Kinds: `spend` (money leaving the owner's pocket, counts toward the month: quick expense, EMI paid, pass renewed, payment made, Balance card recharge) and `ride` (money used from a Balance card's own wallet: lowers that card's balance, never counts toward the month).
  - A Balance card's balance = its opening amount plus its recharges minus its rides.
  - A Loan month is paid when a `spend` entry for that card and settled month exists. Unmarking paid deletes that entry.
  - A Pay card keeps its due date; settling a repeating one moves the date to the same day next month (clamped), a one-time one is marked done. A Pass card keeps its valid-till date, set by the owner on renewal.
- Month total = sum of `spend` entries dated in that month. Owner's decision: recharging the Metro card is spending (money moves from the owner to the card); riding only uses the card's wallet. The card shows both: its balance, and how much was spent on it (recharged) this month. Rides this month are shown on the card as usage, not as spending.
- Entry date (my call): the day the money actually moves, which is the day of the tap. Paying January's EMI on 28 Dec counts in December. Settling several overdue months at once writes one entry per month, all dated today. Migrated paid months, whose real dates are unknown, use their due dates. The Spent sheet and the ride sheet offer Today, Yesterday and a date picker, so a missed day can be back-filled.
- Card deletion (my call): its entries stay, so past totals never change; each entry keeps a snapshot of the card name for the breakdown. The confirm copy says so: "Delete Metro? Its past spending stays in your totals."
- Balance opening amount (my call): entered when the card is created and stored on the card as its opening amount, so it never counts as spending. "About N rides" divides the balance by the highest fare option, which errs on the safe side; the low-balance threshold uses the same rule. A ride can also be logged at a custom amount from the card's plus sheet, for days the fare changed.
- Pass period (owner's decision): no date math. A pass has a "valid till" date. Renewing asks one thing, the new valid-till date, picked from a date field prefilled with one month from today. Renewing early does not extend from the old date. Reminders follow the new date.
- One-off Pass and Pay cards (my call): once settled they move to a collapsed "Done" group at the bottom of Track, deletable from there; their spending stays.

### Migration

On first read of the old loans file (and when restoring an old backup or opening an old vault), each `Loan` becomes a Loan card with the same id, and each paid month becomes a `spend` entry for its EMI amount, dated on that month's due date, settling that month. The old loans file is replaced only after the new file is written. The new track file keeps today's safety net: an unreadable file is set aside, never treated as empty, and restored from the vault copy on the next unlock. The vault JSON gets the new cards and entries in place of `loans`; opening a new vault in an older app build is not supported (my call: only this owner's phone runs the app, and it is always updated as a whole). A unit test covers a loan with paid and unpaid months surviving the move with identical due dates, EMIs left, and paid months.

### Notifications

- The existing 09:00 tick keeps sending loan reminders (3 days before and on the day) and extends the same rule to Pass (N days before the end date and on it) and Pay (3 days before and on the due date). Each has one action: "Mark paid" or "Renewed", which writes the settling entry.
- Balance cards get their own daily alarm at the card's ask time on the chosen days: title "Metro today?", buttons for each fare option plus "No ride". A fare button writes a `ride` entry and replaces the notification with "₹40 logged, ₹320 left" that clears itself. When the balance falls below the threshold, the next ask also says "Low: about 2 rides left".
- Lock screen sees only a public version with no names or amounts, like today.
- Each card can switch its notifications off.
- Scheduling (my call): one inexact alarm at a time, set for the earliest upcoming moment among the 09:00 tick and every Balance card's next ask. Each firing handles everything due and arms the next one. The existing receiver already re-arms after reboot, app update and clock changes; editing a card's ask time or days re-arms too.

### Screens

Track tab, sorted by what needs attention first (overdue, then due soonest), Balance cards next, then the rest:

```
Track                              Dec
+------------------------------------+
|  Spent this month                  |
|  11,840          (dot-matrix)      |
|  ||| || |||| | ||||  (daily bars)  |
|  Metro 1,000  EMIs 8,000  Other... |
+------------------------------------+
+-----------------+ +----------------+
| Metro      320  | | Train pass     |
| about 7 rides   | | 4 days left    |
| spent 1,000 Dec | |                |
| [40] [60] [+]   | | [Renewed]      |
+-----------------+ +----------------+
+------------------------------------+
| Axis Bank car          12.4k       |
| 18 of 36 left, ends Mar 2029       |
| ==========------                   |
| Next 5 Jan, in 18 days             |
+------------------------------------+
| Pay Rahul         2,000   by 20 Dec|
+------------------------------------+
```

- **Month tile**: the big number is the month's spend; swiping it left and right steps months with a spring that carries the finger's velocity; tapping opens the month's entries grouped by day, each deletable with undo.
- **Balance tile**: fare chips log a ride from the tile itself (haptic, the balance number rolls to its new value, toast with Undo). The plus chip opens Recharge.
- **Loan tile**: today's tile, unchanged in look.
- **Pass and Pay tiles**: swipe right when done, like today's next-EMI tile on Home, with Undo.
- **Add**: the existing plus button opens a sheet with two big choices, "Spent" and "New card". "Spent" is a large dot-matrix amount with the numeric keyboard and an optional note with recent notes as chips. "New card" first asks the category (four tiles), then only that category's fields. Loans keep their one-line entry.
- **Home**: the next-due hero covers every card category, not only loans; the "This month" tile shows the month's spend instead of the EMI sum.

### Premium feel

- One spring language: critically damped for layout, a little bounce only after a flick or swipe.
- Every commit gives a haptic tick and an Undo toast; nothing asks "are you sure" except deleting a card.
- Numbers that change animate digit by digit in the dot-matrix face.
- No spinners: everything is local and instant.
- Empty states invite the next action ("Add your Metro card to see what rides cost each month").

## Left to the builder

- Exact class shapes, file layout, and the JSON field names, within the semantics above.
- Alarm mechanics for per-card ask times, staying inexact and idle-friendly.
- How the daily bars are drawn, as long as they cost nothing while scrolling.
