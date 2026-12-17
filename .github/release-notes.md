<!--
  Edit this file before tagging a release.
  Bullet points here appear in the GitHub Release body above the Full Changelog link.
  One line per feature or fix. Keep entries short and user-facing.
  -->

- **Fix**: Singleplayer profiling no longer includes client-side ticks, preventing inflated counts and timings.
- **Fix**: Passenger ticks are measured separately from vehicle ticks, avoiding overlapping attribution in profile totals and hotspot scans.
- **Note**: Entity timings now cover `tick` and `rideTick` calls, excluding surrounding work such as `commonTick` and passenger traversal.
