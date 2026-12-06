from pathlib import Path

paths = [
    Path(r"C:/Legado_Max/app/src/main/java/io/legado/app/ui/widget/recycler/scroller/FastScroller.kt"),
    Path(r"C:/Legado_Max/app/src/androidTest/java/io/legado/app/ui/widget/recycler/scroller/FastScrollerPositionTest.kt"),
]
for path in paths:
    data = path.read_bytes()
    path.write_bytes(data.replace(b"\r\n", b"\n"))
