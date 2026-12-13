Baofeng DM-32UV codeplug for the radio's own CPS

For the radio's Windows CPS only. dmrconf and qdmr cannot read these files, and
dmrconf writes an empty codeplug when given one. For dmrconf or qdmr, add the
"qdmr / dmrconf" target to the recipe instead: it gives a codeplug.yaml.

These CSV files use the layout of the CPS's own export. Start from a codeplug read
from the radio (never File > New), then import them in this order, because each one
refers to names from the ones before it:

    1. dmrids.csv        your DMR ID, which every channel transmits with
    2. talkgroups.csv
    3. rxgrouplist.csv
    4. channels.csv
    5. zones.csv
    6. scanlist.csv

Channels name their scan list, and scan lists name their channels. If the CPS
drops the channels' scan lists because none existed yet, import
channels.csv once more after scanlist.csv.

Check analog channels with CTCSS or DCS tones after the import: tones are written
as 100.0 and D023N, a spelling not yet confirmed against the CPS. Then write the
codeplug to the radio.
