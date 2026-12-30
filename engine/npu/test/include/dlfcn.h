#define RTLD_NOW 0
void *fake_symbol(const char *name);
static inline void *dlopen(const char *n, int f) { (void)f; return (void *)n; }
static inline void *dlsym(void *h, const char *n) { (void)h; return fake_symbol(n); }
static inline const char *dlerror(void) { return "not here"; }
