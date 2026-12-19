# ADR-0052: Zone codes as a channel name suffix, set in the Channels transform

- Status: accepted (2026-12-19)
- Date: 2026-12-19

## Context

Issue #94. The DM-32UV CPS lists a zone's members by channel name (ADR-0030), so every channel name in
its codeplug must be unique. The GD-168 CPS does the same (ADR-0033). The DB25-D (CPEditor)
needs a channel name unique only within each zone that holds it (ADR-0034). qdmr refers to
channels by id and needs no unique names.

Today the CPS targets make names unique by themselves (ADR-0043): the first channel with a
name keeps it, and a later one that clashes takes its first zone's name, shortened
(`Parrot NH BrkMtn`), or `~2` as a last resort. That works, but:

- the owner can't control it from the recipe, and it shows only in a radio's view;
- copies of a name aren't treated alike (the first stays plain);
- the tag's length depends on the zone's name and how much room is left.

The owner's choices (2026-12-19):

- the Channels transform decides the names, with **every** channel name on the radio getting
  its zone's short code, not just the ones that clash;
- the code is a **5-character zone mnemonic**, typically 2 letters for the state and 3 for
  the place, computed by an algorithm (4 characters until the amendment for 17a);
- the **target stage renames nothing automatically**: where a radio needs unique names and
  duplicates are left, the user is **alerted** instead;
- a generation with **any error** in its report is **refused**: no files are written.

## Decision

1. **The profile says what the format needs.** `DeviceProfile` gets
   `channelNames: ChannelNameScope`, which takes one of three values:
    - `ANY`, the default: duplicates are fine;
    - `ZONE`: unique within each zone;
    - `CODEPLUG`: unique across the codeplug.

   Each target sets it on its own profiles:
    - DM-32UV CPS (`dm32uv`) and GD-168 CPS (`gd168`) are `CODEPLUG`;
    - CPEditor (`db25d`) is `ZONE`;
    - every qdmr profile, including its `dm32uv`, is `ANY`.

   The value belongs to the format, not the radio, so the two `dm32uv` profiles differ. The
   transform chain already runs once per target with that target's profile
   (`TransformContext.deviceProfile`), and the common preview runs with `NO_RADIO` (`ANY`).
2. **A zone suffix in Channels** (`transform-names`, 1.2.0). A new `suffix` choice offers:
    - `off`, the default, so existing recipes give the same codeplug;
    - `unique`, "On radios that need unique channel names": applied where the profile is
      `CODEPLUG`;
    - `always`, "On every radio".

   Where it applies, **every** channel in a zone ends in a space and its zone's code
   (`Parrot VTBRK`). That covers repeater and simplex channels alike, and DMR and FM.
   - A channel in several zones takes its first zone's code.
   - A channel in no zone gets no suffix, and one `SUFFIX_NO_ZONE` warning counts them.
3. **The suffix is added last.** It comes after the templates, the abbreviations, the rules
   and the shortening: the name is shortened to the radio's length less 6, and then ` CODE`
   is added. Rules and the device fit therefore never cut a code.
   - With no length limit, the name isn't shortened.
   - Below 11 characters, there's no room: no suffix is added, with one `SUFFIX_NO_ROOM`
     warning.
4. **Zone codes.** Channels computes them from the zone names it sees, after the Zones
   transform's own rules. Each code is at most 5 characters of `A–Z` and `0–9`.
    - **Words:** the name is split at anything that is not a letter or digit, at a
      lowercase-to-uppercase change, and between letters and digits. Everything is then
      uppercased. A word of 2 or 3 capitals in the name (`NH`, `VT`) is kept whole when the
      code has room for it.
    - **First choice:** each word gives its first letter, in name order, up to five. Any
      room left is filled with each word's next consonants and digits, longest word first,
      taking turns. Vowels come last, if a word has nothing else. The letters stay in the
      order they have in the name. Examples:
        - `VT Burke` → `VTBRK`
        - `NH BrkMtn` → `NHBRM`
        - `Manchester` → `MNCHS`
        - `Boston Metro` → `BSTMT`
        - `Mount Washington` → `MNWSH`
    - **Other choices, in order:**
        1. the same pattern with later consonants;
        2. the first four letters of the first choice and a digit, `2` to `9`;
        3. its first three letters and `10` to `99`;
        4. its first two letters and `100` to `999`.
    - **Unique and stable:**
        - Codes are unique ignoring case.
        - Pinned codes (decision 5) are taken first.
        - Then every zone whose first choice no other zone shares keeps it.
        - Zones that share a first choice take their first free choice, in zone-id order,
          not position.

      A new zone can therefore change only the codes of zones that collide with it. A zone
      the Zones rules rename keeps its id, but its code follows its new name.
5. **Pinned codes.** A new `zoneCodes` text block (8 lines high, at most 4,000 characters)
   holds `zone name => CODE` lines, matching the zone's name exactly, ignoring case. Blank
   lines and lines starting with `#` are skipped. These are refused when saved, naming the
   line:
    - a line without `=>`;
    - a code that isn't 1 to 5 of `A–Z0–9`;
    - a zone or a code pinned twice.

   A pin whose zone isn't in the codeplug is reported as `ZONE_CODE_UNUSED` (info).
6. **Reported at the Channels stage:**
    - one `ZONE_CODE` info entry per zone whose code was pinned or isn't its first choice;
    - one `SUFFIX` info entry with how many channels got a suffix.

   The summary row on the Transforms tab gains "Zone suffix: on radios that need unique
   names" and the pinned codes' line count.
7. **Targets rename no channels.** The DM-32UV CPS, GD-168 CPS and CPEditor targets keep
   channel names as they come, apart from making them plain text, which is part of the
   format. They no longer tag or number them. This supersedes ADR-0043 for channel names.
   Zones, scan lists, RX group lists and talkgroups keep today's handling: the fit makes
   them unique codeplug-wide.
8. **An alert for duplicates.** Each such target's `prepare` checks its channel names after
   making them plain text, ignoring case, over the scope its profile declares:
    - Each name still repeated gets one `DUPLICATE_CHANNEL_NAME` **error**, such as
      `12 channels named "Parrot": the CPS lists zone members by name, so each zone will
      hold the first of them. Turn on the zone suffix in Channels, or rename them on this
      radio's Edits tab`.
    - `prepare` also runs for the radio's view of the Codeplug (ADR-0044), so the alert shows
      before generating, beside the radio's other entries.
    - A generation with this error is refused (decision 9).
9. **Errors refuse a generation.** A run first fits the codeplug and calls its target's
   `prepare`, collecting the report. If any entry is an `ERROR`, from any stage, the run
   fails before `write` is called:
    - no files are written;
    - the run's failure message names the error count and the first few errors' codes and
      subjects, such as `refused: 12 errors (DUPLICATE_CHANNEL_NAME "Parrot", ...)`;
    - its report keeps every entry, so the run page lists them.

   The rule is general: today nothing else reports `ERROR`, so it changes nothing else. Any
   later error means the same, so `ERROR` is kept for "this codeplug would be wrong on the
   radio", and anything a radio can live with is a `WARN`. The preview never refuses; it
   shows the errors.

### Amendment for 17a (2026-12-19)

Details settled while building step 17a, within the decisions above:

- **5 characters, not 4 (the owner's request, 2026-12-19).** Codes are up to 5
  characters, typically a state's 2 and a place's 3: a 2- or 3-capital word such as `VT`
  is kept whole, so `VT Burke` → `VTBRK`. The name keeps 10 of a 16-character radio's
  characters, and names under 11 characters get no code. The decisions above are written
  for 5.
- **The space a code takes.** The name is shortened to leave room for a space and the code
  it actually gets, so a 3-character code (`OAK`) leaves one more character for the name.
- **Codes shorter than 5 characters.** A name with fewer letters than that gives a shorter
  code: `Oak` → `OAK`, `FM` → `FM`.
- **Words for the code.**
    - Only the first four words count.
    - A zone name with no letters or digits is coded as if it were named `Zone`.
    - Letters outside A–Z, such as `Ç`, are dropped.
- **Pinned codes** may be written in lowercase; they are uppercased.
- **A pinned name shared by two zones** goes to the first zone by id. The other gets a
  computed code.
- **Channels with no suffix.** A channel that neither the templates nor the rules rename
  and that gets no code (it is in no zone, or the suffix is off) keeps its name unshortened,
  as before. The device fit shortens it.
- **Choosing the radios (the owner's request, 2026-12-19).** The DM-32UV CPS and GD-168
  CPS are both `CODEPLUG`, so the mode alone can't give the codes to one and not the
  other. The owner wants one recipe for every radio, not one per radio. So:
    - Channels gets a **Zone suffix radios** field (`suffixTargets`): the recipe's targets
      separated by commas, as `plugin/profile` (`target-dm32uv-cps/dm32uv`) or a plugin
      alone (`target-dm32uv-cps`).
    - When it lists targets, the suffix applies only to those the mode also allows. Empty
      means every radio the mode allows, as before. The common view is for no target, so it
      gets no codes while the field lists any.
    - `TransformContext` gains `target`, the `plugin/profile` the chain runs for (null for
      the common view). The radio views, the editor's radio layers and generations pass it.
    - The Targets tab shows each target's `plugin/profile` beside its name, so it can be
      copied into the field.

  This takes up the "pick the devices in the transform" alternative, keyed by recipe
  target rather than profile id. That tells the DM-32UV CPS (`target-dm32uv-cps/dm32uv`)
  apart from qdmr's DM-32UV (`target-qdmr/dm32uv`), and needs no list of profiles fixed
  when the plugin is built.

### Amendment for 17b (2026-12-19)

Details settled while building step 17b, within decisions 7 to 9:

- **One shared check.** `DuplicateChannelNames` in the plugin API reports the repeats for
  any target, over the scope its profile declares. A `ZONE` error names the zone. The three
  targets call it from `prepare` with the names they would write.
- **`NameFit.unique` loses its tags and scopes.** Nothing uses them now. It still numbers
  repeated zone, scan list, RX group list and talkgroup names.
- **Writers write what they're given.** The refusal is in the generation, not the writer,
  so a target's `write` called directly still writes repeated names. Their goldens show
  that.
- **Where a refused run's report lives.**
    - **Checking before writing:** the run calls the target's `prepare` once more, after the
      fit and before writing, to collect its entries.
    - **When there's an error:** the run writes `report.json` alone in the run's folder and
      is marked failed, with its counts and the message.
    - **Where the report shows:** the run page and `GET /api/generations/{id}/report` read it
      from there. The artifact stays 404.
    - **When it goes:** the daily purge removes the folders of runs that failed before the
      retention period, leaving the runs failed. Deleting the run removes the folder too.

## Consequences

- The recipe decides every channel name, and the names are the same for every copy at every
  site. The common view shows plain names in `unique` mode, and the radio view shows the
  suffixed ones.
- Six characters of a 16-character name go to the suffix: `Parrot VTBRK` fits, but a long
  talkgroup name loses letters.
- With the suffix off, a CPS codeplug with repeated names now gets errors where it used to
  get `Parrot NH BrkMtn`, and generating for that radio is refused until they are fixed.
  Recipes that relied on ADR-0043 need the suffix turned on. Today's two CPS recipes are the
  owner's.
- A recipe with several targets can generate for its qdmr radio while its CPS radio is
  refused: each target's run is checked on its own.
- The suffix doesn't guarantee unique names. Two channels with the same name in one zone,
  or long names that shorten alike, are still caught by the alert.
- A hand rename on the common layer replaces the whole name, suffix included. A channel moved
  to another zone by hand keeps its old zone's code: the suffix is fixed when the transform
  runs. Hand renames on a radio's layer come before `prepare`, so they can clear an alert.
- `ChannelNameScope` gives any later target a way to say what it needs.

## Alternatives considered

- **Suffix only repeated names**: shorter names, but copies at different sites look
  different, and adding one repeater changes names elsewhere. The owner chose every name.
- **A device limit on channel rules** (`@dm32uv :: (.*) => $1 {zcode}`): general, but rules
  run before shortening, so the fit would cut the code. It would also tie recipes to device
  ids, which qdmr and the CPS share.
- **Codes kept on the IR `Zone`, computed by the Zones transform**: they could then be shown
  in the preview, but that changes the plugin API for one consumer. It can be revisited if
  scan lists or another transform want codes.
- **Pick the devices by profile id in the transform**: the plugin can't list other plugins'
  profiles as fixed options, and qdmr and the DM-32UV CPS share the id `dm32uv`. Taken up by
  recipe target instead, in the amendment for 17a.
- **Write the files anyway, with the errors in the report**: lets the user look at the
  output, but a DM-32UV CPS import would quietly put the wrong channels in zones. The owner
  chose to refuse (2026-12-19).
- **Refuse only for `DUPLICATE_CHANNEL_NAME`**: narrower, but every later error would need
  its own decision. Refusing on any error makes `ERROR` mean one thing.
- **Keep ADR-0043 as a fallback**: the owner asked for nothing automatic in the target stage.
