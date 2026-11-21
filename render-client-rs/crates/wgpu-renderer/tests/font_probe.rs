//! Проверка, что встроенный шрифт покрывает русский интерфейс.

use fontdue::{Font, FontSettings};

const FONT: &[u8] = include_bytes!("../../../assets/fonts/Canada1500-Regular.ttf");

#[test]
fn canada1500_covers_cyrillic_and_latin() {
    let font = Font::from_bytes(FONT, FontSettings::default()).expect("font parses");
    for character in "АБВГДЕЁЖЗИЙКЛМНОПРСТУФХЦЧШЩЪЫЬЭЮЯабвгдеёжзийклмнопрстуфхцчшщъыьэюя".chars()
    {
        assert_ne!(
            0,
            font.lookup_glyph_index(character),
            "missing Cyrillic glyph {character:?}"
        );
    }
    for character in "ABCXYZabcxyz0123456789:./-—…«»".chars() {
        assert_ne!(
            0,
            font.lookup_glyph_index(character),
            "missing Latin glyph {character:?}"
        );
    }
}
