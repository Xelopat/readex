#include <jni.h>
#include <stdint.h>
#include "chm_lib.h"

#define CHM_JNI(method) Java_ru_readex_reader_ChmArchive_##method

JNIEXPORT jlong JNICALL CHM_JNI(open)(JNIEnv *env, jclass cls, jstring path) {
    const char *chars = (*env)->GetStringUTFChars(env, path, 0);
    if (chars == NULL) return 0;
    struct chmFile *file = chm_open(chars);
    (*env)->ReleaseStringUTFChars(env, path, chars);
    return (jlong)(intptr_t)file;
}

struct listing { JNIEnv *env; jobject list; jmethodID add; };

static int collect(struct chmFile *file, struct chmUnitInfo *unit, void *context) {
    struct listing *out = context;
    JNIEnv *env = out->env;
    jstring path = (*env)->NewStringUTF(env, unit->path);
    if (path == NULL) return CHM_ENUMERATOR_FAILURE;
    (*env)->CallBooleanMethod(env, out->list, out->add, path);
    (*env)->DeleteLocalRef(env, path);
    return (*env)->ExceptionCheck(env) ? CHM_ENUMERATOR_FAILURE : CHM_ENUMERATOR_CONTINUE;
}

JNIEXPORT jobject JNICALL CHM_JNI(entries)(JNIEnv *env, jclass cls, jlong handle) {
    jclass listClass = (*env)->FindClass(env, "java/util/ArrayList");
    jmethodID constructor = (*env)->GetMethodID(env, listClass, "<init>", "()V");
    jobject list = (*env)->NewObject(env, listClass, constructor);
    if (list == NULL) return NULL;
    struct listing out = {env, list, (*env)->GetMethodID(env, listClass, "add", "(Ljava/lang/Object;)Z")};
    if (!chm_enumerate((struct chmFile *)(intptr_t)handle, CHM_ENUMERATE_NORMAL | CHM_ENUMERATE_FILES, collect, &out))
        return NULL;
    return list;
}

JNIEXPORT jbyteArray JNICALL CHM_JNI(read)(JNIEnv *env, jclass cls, jlong handle, jstring path) {
    const char *chars = (*env)->GetStringUTFChars(env, path, 0);
    if (chars == NULL) return NULL;
    struct chmFile *file = (struct chmFile *)(intptr_t)handle;
    struct chmUnitInfo unit;
    int status = chm_resolve_object(file, chars, &unit);
    (*env)->ReleaseStringUTFChars(env, path, chars);
    if (status != CHM_RESOLVE_SUCCESS || unit.length == 0 || unit.length > 32 * 1024 * 1024) return NULL;
    jbyteArray result = (*env)->NewByteArray(env, (jsize)unit.length);
    if (result == NULL) return NULL;
    jbyte *buffer = (*env)->GetByteArrayElements(env, result, NULL);
    if (buffer == NULL) return NULL;
    LONGINT64 size = chm_retrieve_object(file, &unit, (unsigned char *)buffer, 0, unit.length);
    (*env)->ReleaseByteArrayElements(env, result, buffer, size == unit.length ? 0 : JNI_ABORT);
    return size == unit.length ? result : NULL;
}

JNIEXPORT void JNICALL CHM_JNI(close)(JNIEnv *env, jclass cls, jlong handle) {
    chm_close((struct chmFile *)(intptr_t)handle);
}
