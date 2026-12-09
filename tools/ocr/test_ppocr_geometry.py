import importlib.util
from pathlib import Path
import json
import tempfile
import unittest

try:
    import cv2
    import numpy as np
except ImportError:
    cv2 = np = None

source = Path(__file__).resolve().parents[2] / 'campus-ai-server/src/main/resources/ocr/ppocr-worker.py'
spec = importlib.util.spec_from_file_location('worker_geometry', source)
worker = importlib.util.module_from_spec(spec)
spec.loader.exec_module(worker)


def strokes(count):
    mask = [[0] * 30 for _ in range(18)]
    for x in range(2, 2 + count * 5, 5):
        for y in range(2, 16):
            mask[y][x] = mask[y][x + 1] = 1
    return mask


class RomanGeometry(unittest.TestCase):
    def test_low_confidence_garbage_never_becomes_an_automatic_course_name(self):
        mask = strokes(3)
        self.assertFalse(worker.line_reliable('yunumn', 0.61488, mask))
        self.assertFalse(worker.line_reliable('课程', 0.84, mask))
        self.assertTrue(worker.line_reliable('课程', 0.85, mask))
        self.assertTrue(worker.line_reliable('III', 0.43, mask, True))

    def test_tiny_original_glyphs_remain_uncertain_even_with_a_high_model_score(self):
        self.assertFalse(worker.line_reliable('教室', 0.999, [[1, 1, 1]] * 9))
        self.assertTrue(worker.line_reliable('教室', 0.999, [[1, 1, 1]] * 10))
        self.assertFalse(worker.line_reliable('', 0.999, strokes(3)))

    def test_split_and_fullwidth_brackets_must_balance_without_inventing_a_missing_character(self):
        for text in ['大学物理II（B）', '工业中心(E5座)E5-513', '课程[A(B)]', 'G座一楼匹克球场']:
            self.assertTrue(worker.balanced_text(text))
        for text in ['公共教学楼D座)D-315', '公共教学楼(D座]D-105', '课程（专业认知', '课程[A(B])']:
            self.assertFalse(worker.balanced_text(text))
    def test_two_strokes_are_not_three_and_three_cannot_be_cut_into_two(self):
        self.assertTrue(worker.roman_candidates(strokes(2), 2))
        self.assertFalse(worker.roman_candidates(strokes(2)))
        self.assertTrue(worker.roman_candidates(strokes(3)))
        self.assertFalse(worker.roman_candidates(strokes(3), 2))

    def test_horizontal_connector_is_not_a_roman_numeral(self):
        mask = strokes(2)
        for x in range(2, 9):
            mask[8][x] = mask[9][x] = 1
        self.assertFalse(worker.roman_candidates(mask, 2))

    def test_missing_short_and_unsupported_marks_are_not_inferred(self):
        self.assertFalse(worker.roman_candidates([]))
        self.assertFalse(worker.roman_candidates([[1, 0, 1]] * 5, 2))
        self.assertFalse(worker.roman_candidates(strokes(2), 4))

    def test_thirteen_pixel_numerals_allow_rounded_three_pixel_stroke_widths(self):
        mask = [[0] * 18 for _ in range(17)]
        for x in [2, 6, 10]:
            for y in range(2, 15):
                for dx in range(3):
                    mask[y][x + dx] = 1
        self.assertTrue(worker.roman_candidates(mask, 3))
        self.assertFalse(worker.roman_candidates(mask, 2))
        left, right = worker.roman_candidates(mask, 3)[0]
        self.assertTrue(worker.parallel_numeral(mask, left, right, 3))

    def test_a_curved_first_stroke_cannot_override_a_chinese_character(self):
        mask = strokes(3)
        for y in range(2, 16):
            mask[y][2] = mask[y][3] = 0
            shift = (y - 2) // 4
            mask[y][2 + shift] = mask[y][3 + shift] = 1
        self.assertFalse(worker.parallel_numeral(mask, 0, 20, 3))

    def test_sparse_edge_pixels_do_not_turn_a_leading_numeral_into_an_interior_mark(self):
        mask = [[0] * 65 for _ in range(22)]
        for x in [7, 11, 16]:
            for y in range(5, 18):
                mask[y][x] = mask[y][x + 1] = 1
        for y in range(3, 19):
            mask[y][35] = mask[y][36] = 1
        mask[4][0] = mask[5][0] = mask[18][0] = mask[19][0] = mask[20][0] = 1
        self.assertTrue(worker.roman_candidates(mask, 3))

    @unittest.skipIf(cv2 is None, 'OpenCV checks run in the production OCR runtime')
    def test_neighbor_border_streaks_do_not_merge_separate_room_lines(self):
        image = np.full((180, 80, 3), [150, 170, 230], dtype=np.uint8)
        for y in [10, 35, 60]:
            for x in [7, 18, 29, 40]:
                image[y:y + 13, x:x + 5] = 255
        image[2:170, 1] = 255
        image[5:7, 0] = 255
        _, mask, boxes = worker.locate_lines(image, cv2, np)
        self.assertEqual(len(boxes), 3)
        self.assertFalse(mask[:, 1].any())
        self.assertTrue(mask[12, 8])

    @unittest.skipIf(cv2 is None, 'OpenCV checks run in the production OCR runtime')
    def test_normal_glyphs_close_to_card_edges_are_preserved(self):
        image = np.full((180, 80, 3), [150, 170, 230], dtype=np.uint8)
        image[10:25, 1:4] = 255
        image[10:25, 9:12] = 255
        image[10:25, 17:20] = 255
        _, mask, boxes = worker.locate_lines(image, cv2, np)
        self.assertEqual(len(boxes), 1)
        self.assertEqual(int(mask[10:25, 1:4].sum()), 45)

    @unittest.skipIf(cv2 is None, 'OpenCV checks run in the production OCR runtime')
    def test_white_gutter_does_not_hide_dark_text_on_a_tall_pastel_card(self):
        for background, foreground in [([238, 209, 216], 25), ([230, 162, 126], 255)]:
            with self.subTest(background=background, foreground=foreground):
                image = np.full((290, 200, 3), 255, dtype=np.uint8)
                image[:, 0] = [234, 229, 224]
                image[3:-3, 5:-5] = background
                for y in [16, 57]:
                    for x in [14, 30, 46, 62]:
                        image[y:y + 20, x:x + 7] = foreground
                _, mask, boxes = worker.locate_lines(image, cv2, np)
                self.assertEqual(len(boxes), 2)
                self.assertFalse(mask[:, :5].any())
                self.assertTrue(mask[16:36, 14:21].all())
                self.assertTrue(mask[57:77, 14:21].all())

    @unittest.skipIf(cv2 is None, 'OpenCV checks run in the production OCR runtime')
    def test_an_edge_streak_connected_to_a_real_glyph_cannot_erase_that_glyph(self):
        image = np.full((180, 80, 3), [150, 170, 230], dtype=np.uint8)
        image[2:170, 78] = 255
        image[40:55, 70:79] = 255
        _, mask, _ = worker.locate_lines(image, cv2, np)
        self.assertEqual(int(mask[40:55, 70:79].sum()), 135)

    @unittest.skipIf(cv2 is None, 'OpenCV checks run in the production OCR runtime')
    def test_soft_halos_can_separate_upright_bars_but_solid_connectors_cannot(self):
        image = np.full((18, 30, 3), 80, dtype=np.uint8)
        for x in [2, 7, 12]:
            image[2:16, x:x + 2] = 255
        image[4:12, 4:7] = 135
        mask = (image[:, :, 0] - 80) / 175 > .25
        strong = worker.solid_ink(image, mask, np)
        self.assertTrue(worker.parallel_numeral(strong.tolist(), 1, 15, 3))
        self.assertFalse(np.any(strong & ~mask))
        image[7:10, 4:7] = 255
        mask = (image[:, :, 0] - 80) / 175 > .25
        self.assertFalse(worker.parallel_numeral(worker.solid_ink(image, mask, np).tolist(), 1, 15, 3))

    @unittest.skipIf(cv2 is None, 'OpenCV checks run in the production OCR runtime')
    def test_higher_contrast_does_not_straighten_a_curved_chinese_stroke(self):
        image = np.full((18, 30, 3), 80, dtype=np.uint8)
        for y in range(2, 16):
            first = 2 + (y - 2) // 4
            image[y, first:first + 2] = 255
            image[y, 9:11] = image[y, 15:17] = 255
        mask = image[:, :, 0] > 100
        self.assertFalse(worker.parallel_numeral(worker.solid_ink(image, mask, np).tolist(), 0, 20, 3))

    @unittest.skipIf(cv2 is None, 'OpenCV checks run in the production OCR runtime')
    def test_empty_header_tile_is_an_uncertain_reading_without_model_inference(self):
        with tempfile.TemporaryDirectory() as private:
            root = Path(private)
            cv2.imwrite(str(root / 'image.png'), np.full((80, 80, 3), 255, dtype=np.uint8))
            (root / 'regions.json').write_text(json.dumps([{'x': 0, 'y': 0, 'width': 80, 'height': 80}]))
            def no_inference(*_args, **_kwargs):
                self.fail('blank tile must not be sent to the recognition model')
            reading = worker.recognize_regions(root / 'image.png', root / 'regions.json', root, no_inference)['regions'][0]
            self.assertFalse(reading['reliable'])
            self.assertEqual(reading['lines'], [])


if __name__ == '__main__':
    unittest.main()
