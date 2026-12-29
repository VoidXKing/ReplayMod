"""Red glass buttons and sliders. jGui is a submodule, so CI patches it before building."""
P = 'jGui/src/main/java/de/johni0702/minecraft/gui/element/'

def between(path, start, end, new):
    s = open(path).read()
    a = s.index(start)
    b = s.index(end, a)
    open(path, 'w').write(s[:a] + new + s[b:])

between(P + 'AbstractGuiButton.java',
        '        //#if MC>=12106\n        //$$ ReadablePoint offset', '        if (this.texture != null) {',
        '''        // Strafer REC glass button. Icon buttons get a light face so dark icons stay visible.
        int w = size.getWidth();
        int h = size.getHeight();
        boolean icon = this.texture != null;
        int fill = icon ? (texture == 2 ? 0xffff8fa8 : texture == 0 ? 0xff6b4a50 : 0xffd9a7b0)
                : (texture == 2 ? 0xd0b01c3c : texture == 0 ? 0x60202028 : 0x90282833);
        int edge = texture == 2 ? 0xffffc2cc : texture == 0 ? 0x30ffffff : 0x55ffffff;
        renderer.drawRect(1, 0, w - 2, 1, edge);
        renderer.drawRect(1, h - 1, w - 2, 1, edge);
        renderer.drawRect(0, 1, 1, h - 2, edge);
        renderer.drawRect(w - 1, 1, 1, h - 2, edge);
        renderer.drawRect(1, 1, w - 2, h - 2, fill);
        if (!icon) renderer.drawRect(1, 1, w - 2, h / 2 - 1, 0x1effffff);

''')

between(P + 'AbstractGuiSlider.java', '        // Draw background', '        // Draw text',
        '''        // Strafer REC glass slider
        renderer.drawRect(0, 0, width, height, 0x55ffffff);
        renderer.drawRect(1, 1, width - 2, height - 2, 0xc0181820);
        int sliderX = (width - 8) * value / steps;
        renderer.drawRect(1, height - 4, sliderX + 3, 3, 0xffe11d48);
        renderer.drawRect(sliderX, 0, 8, height, 0xffe11d48);
        renderer.drawRect(sliderX + 2, 3, 4, height - 6, 0xfffff1f2);

''')
