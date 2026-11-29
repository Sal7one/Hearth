package com.sal7one.hearth.core.vision

data class PaddleProfile(
    val id: String,
    val label: String,
    val languages: Set<String>,
    val recognizer: VisionArtifact,
    val dictionarySha256: String,
) {
    val desktopId: String get() = "paddle-$id"
}

object PaddleArtifacts {
    private fun artifact(id: String, repository: String, revision: String, bytes: Long, sha: String) =
        VisionArtifact(id, "PaddlePaddle", repository, revision, "inference.onnx", bytes, sha)

    val detector = artifact("ocr-detector", "PP-OCRv5_mobile_det_onnx", "e6f4fa85f00e168c862bc462aebca69eef9b3d3d",4826518,"a431985659dc921974177a95adcfbb90fd9e51989a5e04d70d0b75f597b6e61d")
    val profiles = listOf(
        PaddleProfile("latin", "Latin · English & European languages", "en fr de af it es bs pt cs cy da et ga hr uz hu sr id oc is lt mi ms nl no pl sk sl sq sv sw fil tr la az ku lv mt pi ro vi fi eu gl lb rm ca qu".split(' ').toSet(),
            artifact("ocr-latin","latin_PP-OCRv5_mobile_rec_onnx","89d3a50e2c27e2e7cceeab0e944c25c807d5db4f",8042023,"7888113072263cb471b93f66dd5e2ad70548dc526fa1ace760d0d973dd121498"), "4ceed77d5579a6a49592eb049e07af703309823a2119220492a4f5145f7e90df"),
        PaddleProfile("cjk", "Chinese · English · Japanese", setOf("zh","en","ja"),
            artifact("ocr-cjk","PP-OCRv5_mobile_rec_onnx","ed152b8b495f84de93cda5709d768548a9127622",16534782,"da72dc72ca4dc220df0dfde68c1dedc31c58d3e76a25871122e5056227d50092"), "14ccb8e120e701464bd3084acf3b398ffee767e515477ad27d3c80fd5996c180"),
        PaddleProfile("arabic", "Arabic script · Arabic, Persian, Urdu & more", "ar fa ug ur ps ku sd bal en".split(' ').toSet(),
            artifact("ocr-arabic","arabic_PP-OCRv5_mobile_rec_onnx","14aaedcd75825982689ecf5cd64ab33ee083215a",7998947,"799113ebf267fbe742deb99eb36e8d42c9ddc5291ceacf92add41b4d52a59110"), "0ef31502f8842d33ae58f5d24247191231c82315f741802362a46736114a0196"),
        PaddleProfile("cyrillic", "Russian · Ukrainian · Belarusian", setOf("ru","uk","be","en"),
            artifact("ocr-cyrillic","eslav_PP-OCRv5_mobile_rec_onnx","9a32171fc5718746875e1a261818884517975013",7887627,"b3018ef2b09a0250b6e0c8e871c927098363e5fd4df890cc68e8358eb0aaf1bd"), "f215ba1dd8e0af5699746689d3a49d3786ce82c3170b8830006b7344add34620"),
    )

    fun desktopProfile(id: String?): PaddleProfile? = profiles.firstOrNull { it.desktopId == id }
}
