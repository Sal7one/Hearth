#include "desktop_greedy.h"
#include <cassert>
#include <limits>
#include <random>
#include <vector>

int main() {
    std::mt19937 rng(71);
    std::uniform_int_distribution<> score(-64, 63);
    for (int size = 1; size <= 1025; ++size) {
        std::vector<float> values(size);
        for (auto& value : values) value = static_cast<float>(score(rng));
        if (size % 3 == 0) values[rng() % size] = std::numeric_limits<float>::quiet_NaN();
        if (size % 5 == 0) values.back() = std::numeric_limits<float>::infinity();
        int first = 0;
        for (int i = 1; i < size; ++i) if (values[i] > values[first]) first = i;
        assert(hearth::greedyToken(values.data(), size) == first);
    }
    std::vector<float> scores(262144, -std::numeric_limits<float>::infinity());
    assert(hearth::greedyToken(scores.data(), scores.size()) == 0);
    scores[15] = scores[16] = scores.back() = 1;
    assert(hearth::greedyToken(scores.data(), scores.size()) == 15);
    scores.front() = std::numeric_limits<float>::quiet_NaN();
    assert(hearth::greedyToken(scores.data(), scores.size()) == 0);
    for (auto count : {0, -1, 4}) {
        try { hearth::greedyToken(count > 0 ? nullptr : scores.data(), count); assert(false); }
        catch (const std::runtime_error&) {}
    }
}
