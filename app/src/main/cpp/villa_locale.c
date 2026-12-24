/*
 * Bionic's setlocale() only knows C, POSIX and en_US, so Wine (which derives the Windows system and
 * user language from it) always reported English, whatever LC_ALL the container set. Games that ask
 * Windows for the language instead of Steam then started in English.
 *
 * This preloaded shim answers with the locale named by LC_ALL. Character handling is unchanged:
 * bionic is always UTF-8.
 *
 * Build: scripts/build-villa-locale.sh
 */

#define _GNU_SOURCE

#include <dlfcn.h>
#include <locale.h>
#include <stdlib.h>
#include <string.h>

typedef char *(*setlocale_fn)(int, const char *);

/* "it_IT.utf8" style names only; anything bionic already handles is left to it. */
static const char *wanted_locale(void)
{
    static __thread char name[32];
    const char *env = getenv("LC_ALL");
    size_t len = env ? strlen(env) : 0;

    if (len < 5 || len >= sizeof(name) || env[2] != '_' || !strncmp(env, "en_US", 5)) return NULL;
    memcpy(name, env, len + 1);
    return name;
}

char *setlocale(int category, const char *locale)
{
    static setlocale_fn real;
    const char *wanted = wanted_locale();
    char *result;

    if (!real) real = (setlocale_fn)dlsym(RTLD_NEXT, "setlocale");
    if (!real) return (char *)wanted;
    if (!wanted || (category != LC_ALL && category != LC_CTYPE && category != LC_MESSAGES))
        return real(category, locale);

    /* Restoring the name we handed out must succeed as well. */
    result = real(category, locale && !strcmp(locale, wanted) ? "C.UTF-8" : locale);
    if (!result) return NULL;
    if (locale && *locale && strcmp(locale, wanted)) return result;
    return (char *)wanted;
}
