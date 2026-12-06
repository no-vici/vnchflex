# Emoji catalog attribution

`EmojiCatalog.json` is generated from Unicode Emoji 15.1 `emoji-test.txt`.
Names and category assignments are derived from the Unicode Character Database.
English and Vietnamese search names and keywords come from Unicode CLDR 48.2
character annotations.
Skin-tone modifier sequences are intentionally omitted from Funput's first
emoji picker release.

Copyright © 1991–2023 Unicode, Inc. All rights reserved. Distributed under the
[Unicode License v3](https://www.unicode.org/license.txt).

Source: https://www.unicode.org/Public/emoji/15.1/emoji-test.txt
CLDR source: https://github.com/unicode-org/cldr/tree/release-48

Regenerate by passing `emoji-test.txt`, the output path, `--cldr-root` pointing
to a CLDR 48.2 checkout, and `--cldr-version 48.2`.

The iOS resource is the canonical generated output. Android's
`keyboard-ui:syncEmojiCatalog` task copies those exact bytes into its generated
assets, and `keyboard-ui:verifyEmojiCatalogParity` runs before every Android
build. Regeneration therefore uses one command:

```sh
platforms/ios/Scripts/generate-emoji-catalog.py emoji-test.txt \
  platforms/ios/Packages/FunputKit/Sources/KeyboardRenderer/Resources/EmojiCatalog.json \
  --cldr-root cldr --cldr-version 48.2
```
MIT License

Copyright (c) 2026 Funput

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
---

## Adapted from Funput

This `EmojiCatalog.json`, the attribution, and the Kotlin emoji loader/catalog/grid/recents/search classes are adapted from **Funput** (MIT License, Copyright (c) 2026 Funput; `platforms/android/keyboard-ui`, `app.funput...keyboard.ui.emoji`) into `com.vnchflex.vietkeyboard.ime.emoji`. Funput MIT license applies to Funput code; Unicode License v3 applies to Unicode data.

Funput MIT License:

```
MIT License

Copyright (c) 2026 Funput

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```
