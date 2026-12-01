import importlib.util
from collections import Counter
from pathlib import Path
import tempfile
import unittest
import xml.etree.ElementTree as ET

from PIL import Image, ImageDraw

spec = importlib.util.spec_from_file_location('pills_ui', Path(__file__).with_name('ui.py'))
ui = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ui)


class SkillPillsUiTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.xml = Path(self.temporary.name) / 'screen.xml'
        self.png = self.xml.with_suffix('.png')
        self.root = ET.Element('hierarchy')
        self.editor = self.node(text='Please /review-native this', bounds='[10,200][390,280]',
                                **{'class': 'android.widget.EditText'})
        self.image = Image.new('RGB', (400, 400), (31, 31, 31))
        ImageDraw.Draw(self.image).rounded_rectangle((10, 200, 389, 279), radius=25, outline=(42, 42, 42))

    def node(self, parent=None, **attrs):
        return ET.SubElement(self.root if parent is None else parent, 'node',
                             {'package': 'dev.multiprompt.companion.debug', **attrs})

    def pill(self, box=(120, 220, 280, 259)):
        ImageDraw.Draw(self.image).rectangle(box, fill=(96, 165, 250))

    def accent_text(self, box, text, accent=(96, 165, 250)):
        ImageDraw.Draw(self.image).text((box[0], box[1] + (box[3] - box[1]) // 3), text, fill=accent)

    def sent_message(self, text='Please /review-native this', box=(20, 40, 380, 120)):
        self.editor.set('text', 'Message verify-session')
        return self.node(text=text, bounds=f'[{box[0]},{box[1]}][{box[2]},{box[3]}]')

    def check(self, phase='inserted', text='Please /review-native this', pill='/review-native'):
        ET.ElementTree(self.root).write(self.xml)
        self.image.save(self.png)
        return ui.check(self.xml, self.png, phase, text, pill)

    def test_composer_requires_the_accent_not_just_slash_text_or_a_field_border(self):
        with self.assertRaisesRegex(AssertionError, 'Composer skill accent'):
            self.check()
        self.pill()
        self.assertGreaterEqual(self.check()['composer_skill_accent'], ui.ACCENT_MIN_PIXELS)

    def test_composer_detects_the_day_mode_accent(self):
        self.image = Image.new('RGB', (400, 400), (244, 244, 244))
        ImageDraw.Draw(self.image).rounded_rectangle((10, 200, 389, 279), radius=25, outline=(223, 223, 220))
        with self.assertRaisesRegex(AssertionError, 'Composer skill accent'):
            self.check()
        ImageDraw.Draw(self.image).rectangle((120, 220, 280, 259), fill=(0x1D, 0x6F, 0xD8))
        self.assertGreaterEqual(self.check()['composer_skill_accent'], ui.ACCENT_MIN_PIXELS)

    def test_removal_requires_exact_remaining_text_and_no_accent(self):
        self.editor.set('text', 'Keep this')
        self.assertEqual(0, self.check('removed', 'Keep this')['composer_skill_accent'])
        self.pill()
        with self.assertRaisesRegex(AssertionError, 'Composer skill accent'):
            self.check('removed', 'Keep this')
        with self.assertRaisesRegex(AssertionError, 'Wrong composer'):
            self.check('removed', 'Keep /review-native this')

    def test_sent_skill_text_must_paint_the_borderless_accent(self):
        self.sent_message()
        with self.assertRaisesRegex(AssertionError, 'accent'):
            self.check('sent')
        self.accent_text((20, 40, 380, 120), '/review-native')
        result = self.check('sent')
        self.assertEqual(result['sent_pill'], '/review-native')
        self.assertTrue(result['sent_borderless'])
        self.assertGreaterEqual(result['sent_accent_pixels'], 25)
        ImageDraw.Draw(self.image).rounded_rectangle((120, 50, 280, 89), radius=16, outline=(42, 42, 42), fill=(31, 31, 31))
        with self.assertRaisesRegex(AssertionError, 'borderless'):
            self.check('sent')

    def borderless_capture(self, xml):
        root = ET.parse(xml).getroot()
        message = next(node for node in root.iter('node')
                       if node.get('text') == 'Please /review-native this' and node.get('class') != 'android.widget.EditText')
        pill = next(child for child in message.iter('node')
                    if child is not message and child.get('text') == '/review-native')
        message_bounds, pill_bounds = ui.bounds(message), ui.bounds(pill)
        image = Image.open(xml.with_suffix('.png')).convert('RGB')
        bubble = Counter(ui.pixels(image, message_bounds)).most_common(1)[0][0]
        ImageDraw.Draw(image).rectangle(tuple(pill_bounds), fill=bubble)
        ImageDraw.Draw(image).text((pill_bounds[0], pill_bounds[1] + 8), '/review-native', fill=(96, 165, 250))
        image.save(self.png)
        return message_bounds, bubble

    def test_real_sent_accents_survive_theme_colors_but_not_plain_slash_text(self):
        for name in ('a4470175', '4600e0e1'):
            with self.subTest(commit=name):
                fixture = Path(__file__).with_name('fixtures') / f'{name}-sent.xml'
                message_bounds, bubble = self.borderless_capture(fixture)
                result = ui.check(fixture, self.png, 'sent', 'Please /review-native this')
                self.assertEqual(result['sent_pill'], '/review-native')
                self.assertTrue(result['sent_borderless'])
                self.assertEqual(result['sent_message_bounds'], list(message_bounds))
                image = Image.open(self.png).convert('RGB')
                ImageDraw.Draw(image).rectangle(tuple(message_bounds), fill=tuple(bubble))
                ImageDraw.Draw(image).text((message_bounds[0], message_bounds[1] + 8), '/review-native', fill=(20, 20, 20))
                image.save(self.png)
                with self.assertRaisesRegex(AssertionError, 'accent'):
                    ui.check(fixture, self.png, 'sent', 'Please /review-native this')

    def test_real_draft_with_dictation_button_has_no_composer_accent(self):
        fixture = Path(__file__).with_name('fixtures') / 'soft3030-composer-draft.xml'
        result = ui.check(fixture, fixture.with_suffix('.png'), 'draft', 'Please this')
        self.assertEqual(0, result['composer_skill_accent'])

    def test_scroll_uses_the_skill_picker_when_the_chat_also_scrolls(self):
        window = self.node(bounds='[0,0][400,400]')
        self.node(parent=window, bounds='[0,0][400,400]', scrollable='true')
        picker = self.node(parent=window, bounds='[10,80][390,180]', scrollable='true',
                           **{'class': 'android.widget.ScrollView'})
        self.node(parent=picker, text='/pill-guide-01', bounds='[20,90][200,110]')
        ET.ElementTree(self.root).write(self.xml)
        self.assertEqual(ui.picker_swipe(self.xml), (200, 160, 200, 100))
        picker.set('enabled', 'false')
        ET.ElementTree(self.root).write(self.xml)
        with self.assertRaises(AssertionError):
            ui.picker_swipe(self.xml)
        picker.set('enabled', 'true')
        picker.set('bounds', '[10,80][410,180]')
        ET.ElementTree(self.root).write(self.xml)
        with self.assertRaisesRegex(AssertionError, 'clipped'):
            ui.picker_swipe(self.xml)

    def test_a_sent_file_path_must_not_render_an_inline_pill(self):
        message = self.sent_message('Please /home/verifyssh/notes this')
        self.assertEqual(self.check('sent-path', 'Please /home/verifyssh/notes this')['sent_pill'], None)
        self.node(parent=message, text='/home/verifyssh/notes', bounds='[120,50][281,90]')
        with self.assertRaisesRegex(AssertionError, 'file path'):
            self.check('sent-path', 'Please /home/verifyssh/notes this')
        message.remove(message.find('node'))
        self.accent_text((20, 40, 380, 120), '/home/verifyssh/notes')
        with self.assertRaisesRegex(AssertionError, 'accent'):
            self.check('sent-path', 'Please /home/verifyssh/notes this')
        with self.assertRaisesRegex(AssertionError, 'Exact sent message'):
            self.check('sent-path', 'Please /home/verifyssh')

    def test_a_built_in_command_pill_is_checked_as_a_borderless_accent(self):
        message = self.sent_message('Keep /clear this')
        self.node(parent=message, text='/clear', bounds='[120,50][281,90]')
        with self.assertRaisesRegex(AssertionError, 'accent'):
            self.check('sent-command', 'Keep /clear this', '/clear')
        self.accent_text((20, 40, 380, 120), '/clear')
        self.assertEqual(self.check('sent-command', 'Keep /clear this', '/clear')['sent_pill'], '/clear')
        with self.assertRaisesRegex(AssertionError, 'file path'):
            self.check('sent-path', 'Keep /clear this', '/clear')

    def test_a_mid_message_built_in_command_keeps_its_composer_accent(self):
        self.editor.set('text', 'Keep /clear this')
        with self.assertRaisesRegex(AssertionError, 'Composer skill accent'):
            self.check('command', 'Keep /clear this')
        self.pill()
        self.assertGreaterEqual(self.check('command', 'Keep /clear this')['composer_skill_accent'], ui.ACCENT_MIN_PIXELS)

    def test_wrong_draft_missing_picker_and_uncleared_send_fail(self):
        self.pill()
        with self.assertRaisesRegex(AssertionError, 'Wrong composer'):
            self.check('draft', 'Please this')
        with self.assertRaisesRegex(AssertionError, 'picker'):
            self.check('picker')
        with self.assertRaisesRegex(AssertionError, 'clear'):
            self.check('sent')


if __name__ == '__main__':
    unittest.main()
