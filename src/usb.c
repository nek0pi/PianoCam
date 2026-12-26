// One pool per open connection. The Java owner closes the fd before freeing the pool.
#include <jni.h>
#include <errno.h>
#include <linux/usbdevice_fs.h>
#include <sys/ioctl.h>
#include <poll.h>
#include <stdlib.h>
#define COUNT 12
#define PACKETS 10
typedef struct { struct usbdevfs_urb *urbs[COUNT]; } Pool;

JNIEXPORT jlong JNICALL Java_studio_piano_cam_Input_allocate(JNIEnv *e,jclass c){
    return (jlong)calloc(1,sizeof(Pool));
}
JNIEXPORT void JNICALL Java_studio_piano_cam_Input_destroy(JNIEnv *e,jclass c,jlong ptr){
    Pool *p=(Pool*)ptr;
    if(!p) return;
    for(int i=0;i<COUNT;i++) if(p->urbs[i]){
        free(p->urbs[i]->buffer);
        free(p->urbs[i]);
    }
    free(p);
}
JNIEXPORT jint JNICALL Java_studio_piano_cam_Input_stream(JNIEnv *e,jobject obj,jlong ptr,jint fd,jint ep,jint size){
    Pool *p=(Pool*)ptr;
    if(!p || size<4 || size>1024) return -EINVAL;
    jclass cls=(*e)->GetObjectClass(e,obj);
    jmethodID onData=(*e)->GetMethodID(e,cls,"packets","([BI[I)Z");
    jbyteArray data=(*e)->NewByteArray(e,size*PACKETS);
    jintArray sizes=(*e)->NewIntArray(e,PACKETS);
    jint frames[PACKETS];
    if(!sizes || !data || !onData) return -ENOMEM;
    for(int i=0;i<COUNT;i++){
        struct usbdevfs_urb *u=p->urbs[i]=calloc(1,sizeof(*u)+PACKETS*sizeof(struct usbdevfs_iso_packet_desc));
        if(!u) return -ENOMEM;
        u->type=USBDEVFS_URB_TYPE_ISO;
        u->endpoint=ep;
        u->flags=USBDEVFS_URB_ISO_ASAP;
        u->number_of_packets=PACKETS;
        u->buffer_length=size*PACKETS;
        u->buffer=malloc(u->buffer_length);
        if(!u->buffer) return -ENOMEM;
        for(int j=0;j<PACKETS;j++) u->iso_frame_desc[j].length=size;
        if(ioctl(fd,USBDEVFS_SUBMITURB,u)<0) return -errno;
    }
    struct pollfd f={fd,POLLOUT,0};
    for(;;){
        int r=poll(&f,1,700);
        if(r<0 && errno==EINTR) continue;
        if(r<=0) return r<0?-errno:-ETIMEDOUT;
        struct usbdevfs_urb *u=NULL;
        if(ioctl(fd,USBDEVFS_REAPURBNDELAY,&u)<0){
            if(errno==EAGAIN && !(f.revents&(POLLHUP|POLLERR))) continue;
            return -errno;
        }
        if(u->status) return u->status;
        int n=0;
        for(int j=0;j<PACKETS;j++){
            struct usbdevfs_iso_packet_desc d=u->iso_frame_desc[j];
            if(d.status || d.actual_length>size || d.actual_length%4) return -EIO;
            (*e)->SetByteArrayRegion(e,data,n,d.actual_length,(jbyte*)u->buffer+j*size);
            frames[j]=d.actual_length/4;
            n+=d.actual_length;
        }
        if(ioctl(fd,USBDEVFS_SUBMITURB,u)<0) return -errno;
        (*e)->SetIntArrayRegion(e,sizes,0,PACKETS,frames);
        jboolean more=(*e)->CallBooleanMethod(e,obj,onData,data,n,sizes);
        if((*e)->ExceptionCheck(e) || !more) return 0;
    }
}
