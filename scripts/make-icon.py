from PIL import Image, ImageDraw

SIZE = 1024
img = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
d = ImageDraw.Draw(img)

# Vertical/diagonal gradient inside a rounded square.
grad = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
gd = ImageDraw.Draw(grad)
for y in range(SIZE):
    t = y / (SIZE - 1)
    r = int(77 * (1 - t) + 26 * t)
    g = int(137 * (1 - t) + 194 * t)
    b = int(255 * (1 - t) + 160 * t)
    gd.line([(0, y), (SIZE, y)], fill=(r, g, b, 255))
mask = Image.new("L", (SIZE, SIZE), 0)
md = ImageDraw.Draw(mask)
md.rounded_rectangle([24, 24, SIZE - 24, SIZE - 24], radius=230, fill=255)
img.alpha_composite(Image.composite(grad, Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0)), mask))

# Subtle top highlight.
d.rounded_rectangle([44, 44, SIZE - 44, SIZE - 44], radius=210, outline=(255, 255, 255, 45), width=8)

white = (255, 255, 255, 255)
w = 58
# Upper arrow (left to right).
d.line([(248, 390), (776, 390)], fill=white, width=w)
d.line([(690, 302), (778, 390), (690, 478)], fill=white, width=w, joint="curve")
# Lower arrow (right to left).
d.line([(776, 634), (248, 634)], fill=white, width=w)
d.line([(334, 546), (246, 634), (334, 722)], fill=white, width=w, joint="curve")

# Teal status dot.
d.ellipse([484, 824, 540, 880], fill=(38, 211, 168, 255))

# Save multiple sizes in a single ICO.
img.save("F:/1/1111/udp2tcp/windows/icon.ico", sizes=[(16, 16), (24, 24), (32, 32),
                                                     (48, 48), (64, 64), (128, 128), (256, 256)])
img.resize((256, 256), Image.LANCZOS).save("F:/1/1111/udp2tcp/windows/icon.png")
print("icon written")
