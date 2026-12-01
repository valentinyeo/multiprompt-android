#!/usr/bin/env python3
import json
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET

from PIL import Image

OUTLINE_COLORS = ((42, 42, 42), (223, 223, 220))
ACCENT_DELTA = 40
ACCENT_MIN_BLUE = 120
ACCENT_MIN_PIXELS = 25


def bounds(node):
    box = list(map(int, re.findall(r'-?\d+', node.get('bounds', ''))))
    assert len(box) == 4 and box[0] < box[2] and box[1] < box[3], box
    return box


def outline_pixel(pixel):
    return any(all(abs(channel - color) <= 2 for channel, color in zip(pixel, color)) for color in OUTLINE_COLORS)


def outlines(image, box, inset):
    x1, y1, x2, y2 = box
    assert 0 <= x1 < x2 <= image.width and 0 <= y1 < y2 <= image.height, 'Pill is off screen'
    margin = max(3, (y2 - y1) // 10) if inset else 0
    if x1 + margin >= x2 - margin or y1 + margin >= y2 - margin:
        return []
    lines = []
    for y in range(y1 + margin, y2 - margin):
        start = None
        for x in range(x1 + margin, x2 - margin + 1):
            pixel = image.getpixel((x, y)) if x < x2 - margin else None
            grey = pixel is not None and outline_pixel(pixel)
            if grey and start is None:
                start = x
            if not grey and start is not None:
                if x - start >= 24:
                    lines.append((start, x, y))
                start = None
    pairs = [(top, bottom) for top in lines for bottom in lines
             if 12 <= bottom[2] - top[2] <= y2 - y1
             and abs(top[0] - bottom[0]) <= 3 and abs(top[1] - bottom[1]) <= 3]
    return pairs


def pixels(image, box):
    x1, y1, x2, y2 = box
    assert 0 <= x1 < x2 <= image.width and 0 <= y1 < y2 <= image.height, 'Message is off screen'
    data = image.crop((x1, y1, x2, y2)).convert('RGB').tobytes()
    return [tuple(data[index:index + 3]) for index in range(0, len(data), 3)]


def accent_pixels(image, box):
    return sum(1 for pixel in pixels(image, box)
               if pixel[2] - pixel[0] >= ACCENT_DELTA and pixel[2] >= ACCENT_MIN_BLUE)


def composer_bounds(editor):
    x1, y1, x2, y2 = bounds(editor)
    actions = [bounds(child) for child in editor.iter('node')
               if child.get('class') == 'android.widget.Button'
               or child.get('content-desc') in ('Start dictation', 'Send prompt')]
    if actions:
        x2 = min(min(actions)[0] - 1, x2)
    assert x1 < x2, 'Composer text area is missing'
    return [x1, y1, x2, y2]


def picker_swipe(xml):
    root = ET.parse(xml).getroot()
    parents = {child: parent for parent in root.iter() for child in parent}
    windows = [node for node in root if node.tag == 'node' and node.get('visible-to-user') != 'false']
    assert windows, 'Active window is missing'
    window = windows[-1]
    labels = [node for node in window.iter('node') if node.get('text', '').startswith('/pill-guide-')
              and node.get('package') == 'dev.multiprompt.companion.debug']
    assert labels, 'Visible skill guide is missing'
    node = labels[0]
    while node is not window and node.get('scrollable') != 'true':
        assert node.get('enabled') != 'false', 'Picker is disabled'
        node = parents[node]
    assert node is not window and node.get('class') == 'android.widget.ScrollView', 'Skill picker scroll area is missing'
    x1, y1, x2, y2 = bounds(node)
    wx1, wy1, wx2, wy2 = bounds(window)
    assert wx1 <= x1 < x2 <= wx2 and wy1 <= y1 < y2 <= wy2, 'Skill picker is clipped'
    assert node.get('enabled') != 'false' and y2 - y1 >= 20
    return (x1 + x2) // 2, y2 - (y2 - y1) // 5, (x1 + x2) // 2, y1 + (y2 - y1) // 5


def check(xml, screenshot, phase, text, pill='/review-native'):
    nodes = [node for node in ET.parse(xml).getroot().iter('node')
             if node.get('package') == 'dev.multiprompt.companion.debug']
    assert nodes, 'Chat UI is missing'
    image = Image.open(screenshot).convert('RGB')
    editors = [node for node in nodes if node.get('class') == 'android.widget.EditText']
    assert len(editors) == 1, 'Expected one composer'
    editor = editors[0]
    result = dict(screenshot=Path(screenshot).name, text=text)
    if phase in ('sent', 'sent-command', 'sent-removed', 'sent-path'):
        assert editor.get('text') in ('', 'Message verify-session'), 'Send did not clear the composer'
        messages = [node for node in nodes if node.get('class') != 'android.widget.EditText'
                    and node.get('text') == text]
        assert messages, 'Exact sent message is missing'
        if phase == 'sent-path':
            inline = [child for message in messages for child in message.iter('node')
                      if child is not message and child.get('text', '').startswith('/')]
            assert not inline, ('A file path must not render as a skill pill', [child.get('text') for child in inline])
            assert accent_pixels(image, bounds(messages[0])) == 0, 'A file path must paint no skill accent'
            result.update(sent_path=text, sent_pill=None, sent_accent_pixels=0)
            return result
        if phase in ('sent', 'sent-command'):
            message_bounds = bounds(messages[0])
            accent = accent_pixels(image, message_bounds)
            assert accent >= ACCENT_MIN_PIXELS, ('Sent skill text must paint the slate accent colour', accent)
            assert not outlines(image, message_bounds, True), 'Sent skill text must be borderless'
            result.update(sent_pill=pill, sent_borderless=True, sent_accent_pixels=accent,
                          sent_message_bounds=message_bounds)
        else:
            assert accent_pixels(image, bounds(messages[0])) == 0, 'Sent message must paint no skill accent'
    else:
        assert editor.get('text') == text, ('Wrong composer text', editor.get('text'), text)
        if phase in ('picker', 'scrolled'):
            label = '/pill-guide-01' if phase == 'picker' else '/review-native'
            assert any(node.get('text') == label for node in nodes), 'Skill picker is missing'
        else:
            accent = accent_pixels(image, composer_bounds(editor))
            expected = phase in ('inserted', 'removable', 'command')
            assert (accent >= ACCENT_MIN_PIXELS) == expected, (
                'Composer skill accent is missing or survived removal', phase, accent)
            result['composer_skill_accent'] = accent
    return result


if __name__ == '__main__':
    if sys.argv[1] == 'scroll':
        print(*picker_swipe(Path(sys.argv[2])))
        raise SystemExit(0)
    xml, screenshot, phase, text, output, *pill = sys.argv[1:]
    result = check(Path(xml), Path(screenshot), phase, text, *pill)
    path = Path(output)
    states = json.loads(path.read_text()) if path.exists() else {}
    states[phase] = result
    path.write_text(json.dumps(states, indent=2) + '\n')
    print(json.dumps(result, sort_keys=True))
