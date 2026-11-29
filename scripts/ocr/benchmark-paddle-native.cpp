#include "paddle_ocr.h"

#include <chrono>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <limits>

namespace {
struct Frame {
    int width, height;
    std::vector<uint32_t> pixels;
};

Frame readFrame(const char* path) {
    std::ifstream input(path, std::ios::binary);
    std::string magic;
    int width, height, range;
    if (!(input >> magic >> width >> height >> range) || magic != "P6" ||
        width < 1 || height < 1 || width > 2048 || height > 2048 || range != 255) {
        throw std::runtime_error("Expected an 8-bit binary PPM frame up to 2048 pixels per side");
    }
    input.get();
    Frame frame{width, height, std::vector<uint32_t>(static_cast<size_t>(width) * height)};
    for (auto& pixel : frame.pixels) {
        unsigned char rgb[3];
        if (!input.read(reinterpret_cast<char*>(rgb), sizeof(rgb))) throw std::runtime_error("Incomplete PPM frame");
        pixel = 0xff000000u | (uint32_t(rgb[0]) << 16) | (uint32_t(rgb[1]) << 8) | rgb[2];
    }
    return frame;
}
}

int main(int argc, char** argv) {
    if (argc < 7) {
        std::cerr << "usage: paddle-bench DETECTOR RECOGNIZER CLASSES ITERATIONS MAX_SIDE FRAME.ppm [FRAME.ppm ...]\n";
        return 2;
    }
    try {
        const int iterations = std::stoi(argv[4]);
        if (iterations < 1) throw std::invalid_argument("Iterations must be positive");
        const int maxSide = std::stoi(argv[5]);
        std::vector<Frame> frames;
        for (int index = 6; index < argc; ++index) frames.push_back(readFrame(argv[index]));
        hearth::ocr::PaddleOcr reader(argv[1], argv[2], std::stoi(argv[3]));
        std::cout << std::setprecision(std::numeric_limits<float>::max_digits10);
        for (int iteration = 0; iteration < iterations; ++iteration) {
            for (size_t index = 0; index < frames.size(); ++index) {
                const auto& frame = frames[index];
                const auto start = std::chrono::steady_clock::now();
                const auto lines = reader.recognize(frame.pixels.data(), frame.width, frame.height, maxSide);
                const auto elapsed = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - start);
                std::cout << "FRAME " << index << ' ' << elapsed.count() << ' ' << lines.size() << '\n';
                for (const auto& line : lines) {
                    const auto& box = line.box;
                    std::cout << box.x << ' ' << box.y << ' ' << box.width << ' ' << box.height << ' ' << line.text.confidence;
                    for (int token : line.text.tokens) std::cout << ' ' << token;
                    std::cout << '\n';
                }
            }
        }
    } catch (const std::exception& error) {
        std::cerr << error.what() << '\n';
        return 1;
    }
}
