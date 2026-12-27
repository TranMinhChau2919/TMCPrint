/* Đọc lại dữ liệu in bằng thư viện CUPS để chắc chắn đúng chuẩn. */
#include <cups/raster.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
int main(int n, char **v) {
  int fd = open(v[1], O_RDONLY), pages = 0;
  cups_raster_t *r = cupsRasterOpen(fd, CUPS_RASTER_READ);
  cups_page_header2_t h;
  if (!r) { puts("RASTER BAD"); return 1; }
  while (cupsRasterReadHeader2(r, &h)) {
    unsigned char *b = malloc(h.cupsBytesPerLine);
    long black = 0, gray = 0; unsigned y; int corner = 0;
    for (y = 0; y < h.cupsHeight; y++) {
      if (cupsRasterReadPixels(r, b, h.cupsBytesPerLine) != h.cupsBytesPerLine) { printf("RASTER SHORT %u\n", y); return 1; }
      for (unsigned x = 0; x < h.cupsBytesPerLine; x++) { black += b[x] == 0; gray += b[x] > 0 && b[x] < 255; }
      if (y == 500) corner = b[500];
    }
    printf("RASTER page %d %ux%u %udpi bpp%u cs%u black=%ld gray=%ld corner=%d\n", ++pages, h.cupsWidth, h.cupsHeight,
           h.HWResolution[0], h.cupsBitsPerPixel, h.cupsColorSpace, black, gray, corner);
    free(b);
  }
  printf("RASTER pages %d\n", pages);
  return pages != 4;
}
