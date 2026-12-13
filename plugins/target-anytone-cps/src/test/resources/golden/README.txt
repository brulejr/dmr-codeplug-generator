Radioddity GD-168 codeplug for the radio's own CPS

For the radio's Windows CPS only. dmrconf and qdmr cannot read these files, and
dmrconf writes an empty codeplug when given one. For dmrconf or qdmr, add the
"qdmr / dmrconf" target to the recipe instead: it gives a codeplug.yaml.

Unzip these files into one folder. In the CPS, read the radio first, then import:
the import asks for an .LST file; choose codeplug.LST, which lists the 6 CSV files
to read. Then write the codeplug to the radio.

Only the generated files are listed, under the numbers the CPS's own export uses.
If the CPS refuses that, upload a base export (a ZIP of a folder the CPS
exported) in the recipe's settings for this target: its settings files are then
carried along and the .LST lists them all.

Check analog channels with CTCSS or DCS tones after the import: tones are written
as 88.5 and D023N, a spelling not yet confirmed against the CPS.
