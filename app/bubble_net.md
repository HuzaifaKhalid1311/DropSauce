# bubble_net.weights

`src/main/res/raw/bubble_net.weights` finds speech bubbles for guided reading and hold to zoom.

- It only holds numbers: the weights of two small neural networks. There is no code in it, and it works offline.
- `BubbleNet.kt` reads and runs it in plain Kotlin. The layout of the file is in its `read` function.
- It was trained from scratch for DropSauce, on about 4,200 comic pages and 3,600 pages with drawn practice bubbles.
- The bubbles on those pages were first marked by [comic-text-and-bubble-detector](https://huggingface.co/ogkalu/comic-text-and-bubble-detector) (Apache 2.0), and unclear ones were reviewed afterwards. Nothing from that model is in the file.
- The comic pages are copyrighted, so they are not included here.
- License: GPL-3.0-or-later, like the rest of the app.
