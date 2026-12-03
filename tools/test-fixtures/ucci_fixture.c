/* Deterministic UCCI peer for protocol and Android installer integration tests. */
#include <stdio.h>
#include <string.h>
int main(void) {
    char line[4096]; int black=0;
    setvbuf(stdout,NULL,_IOLBF,0);
    while (fgets(line,sizeof line,stdin)) {
        if(!strncmp(line,"ucci",4)) puts("id name TCHESS protocol fixture\noption threads type spin default 1 min 1 max 8\nucciok");
        else if(!strncmp(line,"isready",7)) puts("readyok");
        else if(!strncmp(line,"position",8)) black=strstr(line,"moves h2e2")!=NULL || strstr(line," b -")!=NULL;
        else if(!strncmp(line,"go",2)){
            const char *m=black?"b9c7":"h2e2";
            printf("info depth 1 score 15 pv %s\nbestmove %s\n",m,m);
        }else if(!strncmp(line,"quit",4))return 0;
    }
    return 0;
}
