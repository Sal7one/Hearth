import unittest

from catalog import local_models


class AndroidCatalogTest(unittest.TestCase):
    def test_cohere_2b_precisions_are_distinct_downloadable_options(self):
        downloads = local_models("android", include_imports=False)
        full = [model_id for model_id in downloads["Cohere Transcribe 2"]
                if model_id == "cohere-transcribe-2.0" or model_id.startswith("cohere-transcribe-2.0-q")]
        self.assertEqual(["cohere-transcribe-2.0", "cohere-transcribe-2.0-q5_k_m"], full)
