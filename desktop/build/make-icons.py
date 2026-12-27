# Draws the icon (the same safe door as the Android app) in every size: icon.ico, icon.png, iconset/ for macOS.
# Usage: python build/make-icons.py   (needs Pillow)
import os
from PIL import Image, ImageDraw

HERE = os.path.dirname(os.path.abspath(__file__))
S = 8  # supersampling


def draw(size, inset=0.0, radius=0.225):
    n = size * S
    im = Image.new('RGBA', (n, n), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    a = n * inset
    w = n - 2 * a
    d.rounded_rectangle([a, a, n - a - 1, n - a - 1], w * radius, fill=(20, 22, 42, 255))
    # drawing of logo.svg: viewBox 12 16 80 80
    k = w / 80.0
    X = lambda v: a + (v - 12) * k
    Y = lambda v: a + (v - 16) * k
    white = (255, 255, 255, 255)
    dark = (20, 22, 42, 255)
    small = size < 40  # fewer details where they would only be noise
    t = 5.4 if small else 4
    d.rounded_rectangle([X(31 - t / 2), Y(31 - t / 2), X(77 + t / 2), Y(77 + t / 2)], (6 + t / 2) * k, fill=white)
    d.rounded_rectangle([X(31 + t / 2), Y(31 + t / 2), X(77 - t / 2), Y(77 - t / 2)], (6 - t / 2) * k, fill=dark)

    def ring(r, sw):
        d.ellipse([X(52 - r - sw / 2), Y(54 - r - sw / 2), X(52 + r + sw / 2), Y(54 + r + sw / 2)], fill=white)
        d.ellipse([X(52 - r + sw / 2), Y(54 - r + sw / 2), X(52 + r - sw / 2), Y(54 + r - sw / 2)], fill=dark)

    def line(x1, y1, x2, y2, sw):
        d.rounded_rectangle([X(min(x1, x2) - sw / 2), Y(min(y1, y2) - sw / 2), X(max(x1, x2) + sw / 2), Y(max(y1, y2) + sw / 2)], sw / 2 * k, fill=white)

    ring(11 if small else 10, 5.4 if small else 3.5)
    if not small:
        d.ellipse([X(49.5), Y(51.5), X(54.5), Y(56.5)], fill=white)
        for p in ((52, 39.5, 52, 42), (52, 66, 52, 68.5), (37.5, 54, 40, 54), (64, 54, 66.5, 54)):
            line(*p, 2.5)
        line(71, 47, 71, 61, 4)
        for x, y, ww, hh in ((27, 39, 4, 7), (27, 62, 4, 7), (38, 77, 7, 4), (63, 77, 7, 4)):
            d.rectangle([X(x), Y(y), X(x + ww), Y(y + hh)], fill=white)
    return im.resize((size, size), Image.LANCZOS)


def ico(path, sizes):
    images = [draw(s) for s in sizes]
    images[-1].save(path, format='ICO', append_images=images[:-1], sizes=[(s, s) for s in sizes])


ico(os.path.join(HERE, 'icon.ico'), [16, 20, 24, 32, 40, 48, 64, 128, 256])
draw(512).save(os.path.join(HERE, 'icon.png'), optimize=True)
os.makedirs(os.path.join(HERE, 'iconset'), exist_ok=True)
for s in (16, 32, 64, 128, 256, 512, 1024):
    draw(s, inset=0.098).save(os.path.join(HERE, 'iconset', f'{s}.png'), optimize=True)  # macOS keeps a margin around icons
print('icons ready')
