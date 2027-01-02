/* Linux test build of the launcher's server: gcc -O2 -Wall -o server-test server-test.c ; ./server-test page.html */
#include "server.c"
int main(int argc, char **argv) {
  static unsigned char page[1 << 20]; size_t n = 0;
  if (argc > 1) { FILE *f = fopen(argv[1], "rb"); if (f) { n = fread(page, 1, sizeof page, f); fclose(f); } }
  if (!n) { strcpy((char *)page, "<html>test</html>"); n = strlen((char *)page); }
  int port = tl_server_start(page, n, "test"); if (!port) { fprintf(stderr, "no port\n"); return 1; }
  printf("PORT %d\n", port); fflush(stdout);
  for (;;) if (tl_server_poll(200)) { printf("EXIT\n"); fflush(stdout); return 0; }
}
