# Statistics - assessments per security catalog

Statistics (administrators and information security managers) show a section **Assessments per security catalog (last 12 months)**
above the existing charts.

## Period and definitions

- The period is the rolling last 12 months **including the current month** (for example 2026-01 to 2026-12).
- **Created** = assessments whose creation date lies in the period.
- **Finished** = assessments in status *Closed* whose close date lies in the period. A reopened assessment does not count as finished
  (its close date is cleared).

## Cards

The card **All catalogs** comes first, then one card for every security catalog with at least one created or finished assessment in the
period, sorted by created (highest first), then by name. Catalogs without activity are listed in a collapsed section.

Each card shows:

- the big numbers *created* and *finished*,
- the change against the previous 12 months (up / down with percent, or *new* when the previous value was 0),
- the finish rate (finished / created; a dash when nothing was created),
- a small bar chart of created and finished assessments per month. **Show data as table** gives the same data as a table for screen
  readers and keyboard users. The chart is not animated when the system asks for reduced motion.

The numbers are counted in the database and are the same as in the API (`GET /api/dashboard`, block `catalogKpis`). The API follows
the same access rule as the page: administrators and information security managers only.
