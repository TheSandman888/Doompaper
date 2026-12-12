# Third-Party Notices, Credits & Legal Disclaimers

Doompaper is an independent open-source Android project. This file documents all third-party projects, open-source licenses, inspirations, and trademark disclaimers applicable to Doompaper.

---

## 1. Non-Affiliation & Trademark Disclaimer

Doompaper is an independent, fan-made software project and is **not affiliated with, endorsed by, or sponsored by id Software LLC, Bethesda Softworks LLC, or ZeniMax Media Inc.**

- No proprietary commercial game assets or IWAD files are bundled with or distributed by Doompaper.
- Users who choose to import a local `.wad` file via Android's system document picker are responsible for supplying their own legally obtained copy.
- All third-party product names, logos, and trademarks are the property of their respective owners and are referenced strictly for compatibility or attribution purposes.

---

## 2. Freedoom Project (Optional Downloadable Campaign WADs)

Doompaper offers an optional user-initiated download of **Freedoom: Phase 1** and **Freedoom: Phase 2** directly from the official Freedoom GitHub releases (`https://github.com/freedoom/freedoom` / `https://freedoom.github.io`). Freedoom game data is **not** bundled in the APK.

Freedoom is distributed under the **3-Clause BSD License**:

```text
Copyright © 2001–2025 Contributors to the Freedoom project.
All rights reserved.

Redistribution and use in source and binary forms, with or without
modification, are permitted provided that the following conditions are met:

1. Redistributions of source code must retain the above copyright notice,
   this list of conditions and the following disclaimer.
2. Redistributions in binary form must reproduce the above copyright notice,
   this list of conditions and the following disclaimer in the documentation
   and/or other materials provided with the distribution.
3. Neither the name of the Freedoom project nor the names of its contributors
   may be used to endorse or promote products derived from this software
   without specific prior written permission.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR CONTRIBUTORS BE
LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
POSSIBILITY OF SUCH DAMAGE.
```

---

## 3. VAGO Solutions — MultiVec 1.3M Model Weights & Tokenizer (Apache-2.0)

Doompaper bundles the **VAGO Solutions `SauerkrautLM-Doom-MultiVec-1.3M`** 1.3M-parameter ModernBERT-Hash + depth-embedding + attention-pooling model weights converted to LiteRT format (`app/src/main/assets/sauerkraut_doom_model.tflite`) together with its character tokenizer (`app/src/main/assets/tokenizer.json`).

- **Source:** `https://huggingface.co/VAGOsolutions/SauerkrautLM-Doom-MultiVec-1.3M`
- **License:** Apache License, Version 2.0 (`https://www.apache.org/licenses/LICENSE-2.0`)

---

## 4. Open-Source Libraries Used

Doompaper is built with the following open-source libraries, each licensed under the **Apache License, Version 2.0** (`https://www.apache.org/licenses/LICENSE-2.0`):

- **AndroidX Core KTX** (`androidx.core:core-ktx`) — Copyright © The Android Open Source Project (Apache-2.0)
- **AndroidX Activity Compose** (`androidx.activity:activity-compose`) — Copyright © The Android Open Source Project (Apache-2.0)
- **AndroidX Lifecycle Compose** (`androidx.lifecycle:lifecycle-runtime-compose`, `lifecycle-viewmodel-compose`) — Copyright © The Android Open Source Project (Apache-2.0)
- **Jetpack Compose UI & Material 3** (`androidx.compose.ui:*`, `androidx.compose.material3:material3`, `androidx.compose.material:material-icons-extended`) — Copyright © The Android Open Source Project (Apache-2.0)
- **Google AI Edge LiteRT & LiteRT GPU** (`com.google.ai.edge.litert:litert`, `litert-gpu`) — Copyright © Google LLC (Apache-2.0)
- **Kotlin Standard Library & Compiler** (`org.jetbrains.kotlin`) — Copyright © JetBrains s.r.o. and Kotlin contributors (Apache-2.0)
