"""Render ADIS's original geometric A mark; no third-party images or fonts."""
import math
from pathlib import Path
import struct
import zlib

ROOT = Path(__file__).resolve().parent.parent / "resources"


def distance(x, y, ax, ay, bx, by):
    t = max(0, min(1, ((x-ax)*(bx-ax)+(y-ay)*(by-ay))/((bx-ax)**2+(by-ay)**2)))
    return math.hypot(x-ax-t*(bx-ax), y-ay-t*(by-ay))


def png(size):
    data = bytearray()
    for iy in range(size):
        data.append(0)
        for ix in range(size):
            sums = [0, 0, 0, 0]
            for dx, dy in [(0.25, 0.25), (0.75, 0.25), (0.25, 0.75), (0.75, 0.75)]:
                x, y = (ix+dx)*256/size, (iy+dy)*256/size
                outside = math.hypot(max(0, abs(x-128)-70), max(0, abs(y-128)-70)) > 52
                color = (0, 0, 0, 0) if outside else (183, 207, 146, 255)
                if not outside and (min(distance(x,y,65,181,121,67), distance(x,y,121,67,139,67), distance(x,y,139,67,193,181), distance(x,y,87,141,172,141)) < 8 or math.hypot(x-128,y-203) < 10):
                    color = (24, 34, 18, 255)
                for i, c in enumerate(color):
                    sums[i] += c
            data.extend(c//4 for c in sums)
    def chunk(kind, payload):
        return struct.pack('>I', len(payload))+kind+payload+struct.pack('>I', zlib.crc32(kind+payload))
    return b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',struct.pack('>IIBBBBB',size,size,8,6,0,0,0))+chunk(b'IDAT',zlib.compress(bytes(data),9))+chunk(b'IEND',b'')


ROOT.mkdir(exist_ok=True)
sizes = [16,32,48,64,128,256]
images = [png(size) for size in sizes]
(ROOT/'adis.png').write_bytes(images[-1])
offset = 6+16*len(images)
directory = bytearray(struct.pack('<HHH',0,1,len(images)))
for size, image in zip(sizes, images):
    directory.extend(struct.pack('<BBBBHHII',size%256,size%256,0,0,1,32,len(image),offset))
    offset += len(image)
(ROOT/'adis.ico').write_bytes(bytes(directory)+b''.join(images))
print('ADIS icon generated: 16 / 32 / 48 / 64 / 128 / 256 px')
