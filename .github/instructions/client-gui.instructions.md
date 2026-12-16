---
description: TCDCommons dashboard widget lifecycle
applyTo: 'src/main/java/netcrafts/detective/client/**/*.java'
---

# Dashboard widgets

TCDCommons initializes button labels during `clearAndInit()`. When adding a button after the screen has already initialized, add it to its parent first, then call `clearAndInit()` on the button; otherwise its label can remain invisible until the screen is reopened. Preserve the existing scroll and coordinate behavior when rebuilding results.
