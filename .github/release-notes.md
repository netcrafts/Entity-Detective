<!--
  Edit this file before tagging a release.
  Bullet points here appear in the GitHub Release body above the Full Changelog link.
  One line per feature or fix. Keep entries short and user-facing.
  -->

- **New**: All-types profiles include scheduled block and fluid tick costs alongside entities and block entities. Random ticks are not included.
- **New**: Locate observed block and fluid tick positions in the dashboard or with `/ed entity locate --bt <type>` and `--ft <type>`. Each scan observes updates for 100 server ticks.
- **Dashboard**: Profile results now show color-coded categories, average update rates, and direct links to Locate.
- **Fix**: Singleplayer profiling excludes client-side ticks, and passenger ticks are measured separately from vehicle ticks to avoid overlapping attribution.
- **Note**: Entity timings cover `tick` and `rideTick`, excluding surrounding work such as `commonTick` and passenger traversal. Scheduled Locate may miss infrequent updates.
