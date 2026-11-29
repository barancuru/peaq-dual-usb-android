"""Write a two-color PPM image for the future single-panel experiment."""
import argparse
from pathlib import Path

LIGHT = bytes((255, 255, 255))
DARK = bytes((0, 0, 0))


def write_checkerboard(path: Path, width: int, height: int, tile: int) -> None:
    if min(width, height, tile) <= 0:
        raise ValueError("dimensions and tile size must be positive")
    even_row = b"".join(LIGHT if x // tile % 2 == 0 else DARK for x in range(width))
    odd_row = b"".join(DARK if x // tile % 2 == 0 else LIGHT for x in range(width))
    with path.open("xb") as output:
        output.write(f"P6\n{width} {height}\n255\n".encode("ascii"))
        for y in range(height):
            output.write(even_row if y // tile % 2 == 0 else odd_row)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument("--width", type=int, required=True)
    parser.add_argument("--height", type=int, required=True)
    parser.add_argument("--tile", type=int, default=32)
    args = parser.parse_args()
    try:
        write_checkerboard(args.output, args.width, args.height, args.tile)
    except (ValueError, OSError) as error:
        parser.error(str(error))


if __name__ == "__main__":
    main()
