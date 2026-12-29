#pragma once

#include <array>
#include <cmath>
#include <cstddef>
#include <optional>

namespace tenbitrec::engine {

using Vector3 = std::array<double, 3>;

// Row-major 3x3 matrix in double precision. All color matrices are built with it on the CPU.
struct Matrix3 {
    std::array<Vector3, 3> rows{};

    static constexpr Matrix3 diagonal(const Vector3& d) {
        return {{{{d[0], 0.0, 0.0}, {0.0, d[1], 0.0}, {0.0, 0.0, d[2]}}}};
    }
    static constexpr Matrix3 identity() { return diagonal({1.0, 1.0, 1.0}); }
};

constexpr Vector3 operator*(const Matrix3& m, const Vector3& v) {
    Vector3 result{};
    for (std::size_t r = 0; r < 3; ++r) {
        result[r] = m.rows[r][0] * v[0] + m.rows[r][1] * v[1] + m.rows[r][2] * v[2];
    }
    return result;
}

constexpr Matrix3 operator*(const Matrix3& a, const Matrix3& b) {
    Matrix3 result;
    for (std::size_t r = 0; r < 3; ++r) {
        for (std::size_t c = 0; c < 3; ++c) {
            result.rows[r][c] =
                a.rows[r][0] * b.rows[0][c] + a.rows[r][1] * b.rows[1][c] + a.rows[r][2] * b.rows[2][c];
        }
    }
    return result;
}

constexpr Matrix3 operator*(double scale, const Matrix3& m) {
    return Matrix3::diagonal({scale, scale, scale}) * m;
}

// weight * a + (1 - weight) * b
constexpr Matrix3 blend(const Matrix3& a, const Matrix3& b, double weight) {
    Matrix3 result;
    for (std::size_t r = 0; r < 3; ++r) {
        for (std::size_t c = 0; c < 3; ++c) {
            result.rows[r][c] = weight * a.rows[r][c] + (1.0 - weight) * b.rows[r][c];
        }
    }
    return result;
}

// Empty when the matrix is singular or not finite.
inline std::optional<Matrix3> inverse(const Matrix3& m) {
    const auto& a = m.rows;
    const auto cofactor = [&a](std::size_t r, std::size_t c) {
        const std::size_t r1 = (r + 1) % 3;
        const std::size_t r2 = (r + 2) % 3;
        const std::size_t c1 = (c + 1) % 3;
        const std::size_t c2 = (c + 2) % 3;
        return a[r1][c1] * a[r2][c2] - a[r1][c2] * a[r2][c1];
    };
    const double determinant = a[0][0] * cofactor(0, 0) + a[0][1] * cofactor(0, 1) + a[0][2] * cofactor(0, 2);
    if (!std::isfinite(determinant) || std::abs(determinant) < 1e-12) {
        return std::nullopt;
    }
    Matrix3 result;
    for (std::size_t r = 0; r < 3; ++r) {
        for (std::size_t c = 0; c < 3; ++c) {
            result.rows[r][c] = cofactor(c, r) / determinant;
        }
    }
    return result;
}

} // namespace tenbitrec::engine
