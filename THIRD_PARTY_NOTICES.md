# Third-party notices

## QYCottage/BedrockTools v1.5.18

Rabbit's native ReplayCore (`app/src/main/cpp/replay`) includes a small subset of
signature strings and field offsets adapted from QYCottage/BedrockTools v1.5.18
(https://github.com/QYCottage/BedrockTools). BedrockTools is distributed under the
MIT License:

```
MIT License

Copyright (c) 2026 RadiantByte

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

Only signature patterns/offsets were adapted. No BedrockTools module, UI, event bus or
injection framework is bundled. Rabbit does not include or copy any Flarial code.

## GlossHook

`librabbitreplay.so` links the existing project static library
`app/src/main/cpp/preloader/lib/ARM64/libGlossHook.a`. See the preloader and GlossHook
license notices already present in this repository for its terms.
