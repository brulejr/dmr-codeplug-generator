# Sample files

Made-up data for trying the application; the callsigns (`N0CALL` and so on) and places
are placeholders.

To convert a CPEditor channel export (Radioddity DB25-D and similar) into the import
format, run `scripts/cpeditor-to-csv.py EXPORT.csv`; it writes `EXPORT-import.csv` beside
the export.

- `sample-repeaters.csv`: the CSV import format of `PLAN.md` §6.4. Four repeaters (DMR,
  FM, mixed) and two simplex channels. The `Sample Broken` row lacks its DMR color code
  on purpose: the import skips it with a warning for line 5.
