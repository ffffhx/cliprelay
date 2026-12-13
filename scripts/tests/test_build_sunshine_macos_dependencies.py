import tempfile
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from build_sunshine_macos_dependencies import patch_boost_locale_cmake


SAMPLE_BOOST_LOCALE_CMAKE = """\
set(sources_inc ${sources})
list(FILTER sources_inc EXCLUDE REGEX "^src/")
source_group(TREE "${CMAKE_CURRENT_SOURCE_DIR}/src" PREFIX "sources" FILES ${sources_src})
source_group(TREE "${CMAKE_CURRENT_SOURCE_DIR}/include/boost/locale" PREFIX "headers" FILES ${sources_inc})
source_group("headers" FILES "include/boost/locale.hpp")
"""


class BuildSunshineMacosDependenciesTests(unittest.TestCase):
    def test_patch_boost_locale_cmake_excludes_root_header_for_cmake_4(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            cmake_file = root / 'libs/locale/CMakeLists.txt'
            cmake_file.parent.mkdir(parents=True)
            cmake_file.write_text(SAMPLE_BOOST_LOCALE_CMAKE, encoding='utf-8')

            patch_boost_locale_cmake(root)
            patched = cmake_file.read_text(encoding='utf-8')
            self.assertIn(
                'list(FILTER sources_inc EXCLUDE REGEX "(^|/)include/boost/locale\\\\.hpp$")',
                patched,
            )

            # Re-running the patch is idempotent.
            patch_boost_locale_cmake(root)
            self.assertEqual(patched, cmake_file.read_text(encoding='utf-8'))

    def test_patch_boost_locale_cmake_rejects_unexpected_source_group_block(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            cmake_file = root / 'libs/locale/CMakeLists.txt'
            cmake_file.parent.mkdir(parents=True)
            cmake_file.write_text('project(boost_locale)\n', encoding='utf-8')
            with self.assertRaises(RuntimeError):
                patch_boost_locale_cmake(root)


if __name__ == '__main__':
    unittest.main()
