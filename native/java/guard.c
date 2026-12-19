#define _GNU_SOURCE
#include <dlfcn.h>
#include <pthread.h>
/* Java asks for thread stacks with no guard page. Keep one page, so memory next to a stack never joins it. */
int pthread_attr_setguardsize(pthread_attr_t*a,size_t n){
  static int(*real)(pthread_attr_t*,size_t); if(!real)real=dlsym(RTLD_NEXT,"pthread_attr_setguardsize");
  return real(a,n?n:4096);}
