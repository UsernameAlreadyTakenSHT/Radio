/*
 * Radio - the RTL-SDR key plugged into the phone, served inside the app.
 * Copyright (C) 2026 UsernameAlreadyTakenSHT
 *
 * This program is free software: you can redistribute it and/or modify it under the terms of
 * the GNU General Public License as published by the Free Software Foundation, either version 3
 * of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * Android opens the USB device and hands over a file descriptor; librtlsdr drives the key
 * through it. The samples are served as rtl_tcp on a loopback port, to one client at a time:
 * the receivers read a key on this phone exactly as they read one on a PC, after showing the
 * secret the app chose when it opened the key. Any app of the phone can connect to a loopback
 * port; without the secret it gets nothing, neither the samples nor a say on the tuner or on
 * the antenna power.
 */

#include <arpa/inet.h>
#include <errno.h>
#include <jni.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <pthread.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <unistd.h>

#include <android/log.h>

#include "rtl-sdr.h"

#define TAG "RadioUsb"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)

/* Two seconds of DAB samples: what the receiver may fall behind before samples are dropped. */
#define RING_SIZE (8u << 20)
#define USB_BUFFERS 15
#define USB_BUFFER_BYTES (64 * 1024)
#define SEND_CHUNK (64 * 1024)

#define TOKEN_BYTES 16

#define ERR_SOCKET (-100)
#define ERR_MEMORY (-101)

struct key {
	rtlsdr_dev_t *dev;
	uint8_t token[TOKEN_BYTES]; /* what a client must send first */
	int listener;
	int port;
	pthread_t server;

	pthread_mutex_t lock;
	pthread_cond_t ready;
	int stop;      /* the key is being closed */
	int client;    /* the connected socket, or -1 */
	int streaming; /* a client is being served */
	int lost;      /* the key stopped answering: unplugged */

	uint8_t *ring;
	size_t head;
	size_t count;
	unsigned long dropped;
};

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static struct key *g_key;

static int is_streaming(struct key *k)
{
	pthread_mutex_lock(&k->lock);
	int on = k->streaming;
	pthread_mutex_unlock(&k->lock);
	return on;
}

/* Ends the current client's connection, which wakes whoever reads or writes it. */
static void hang_up(struct key *k)
{
	pthread_mutex_lock(&k->lock);
	if (k->client >= 0)
		shutdown(k->client, SHUT_RDWR);
	pthread_mutex_unlock(&k->lock);
}

/* From librtlsdr's USB thread: one buffer of I/Q bytes. */
static void on_samples(unsigned char *buf, uint32_t len, void *ctx)
{
	struct key *k = ctx;

	pthread_mutex_lock(&k->lock);
	if (!k->streaming) {
		pthread_mutex_unlock(&k->lock);
		rtlsdr_cancel_async(k->dev);
		return;
	}
	if (k->count + len <= RING_SIZE) {
		size_t tail = (k->head + k->count) % RING_SIZE;
		size_t first = RING_SIZE - tail < len ? RING_SIZE - tail : len;
		memcpy(k->ring + tail, buf, first);
		memcpy(k->ring, buf + first, len - first);
		k->count += len;
		pthread_cond_signal(&k->ready);
	} else {
		/* Whole buffers only, an even number of bytes: I and Q stay paired. */
		k->dropped++;
	}
	pthread_mutex_unlock(&k->lock);
}

static void *usb_thread(void *arg)
{
	struct key *k = arg;
	int r = rtlsdr_read_async(k->dev, on_samples, k, USB_BUFFERS, USB_BUFFER_BYTES);

	/* Returning while a client is served: the key was unplugged. */
	pthread_mutex_lock(&k->lock);
	int lost = k->streaming;
	if (lost)
		k->lost = 1;
	pthread_mutex_unlock(&k->lock);
	if (lost) {
		LOGW("the key stopped answering (%d)", r);
		hang_up(k);
	}
	return NULL;
}

static void *send_thread(void *arg)
{
	struct key *k = arg;

	for (;;) {
		pthread_mutex_lock(&k->lock);
		while (k->count == 0 && k->streaming)
			pthread_cond_wait(&k->ready, &k->lock);
		if (!k->streaming) {
			pthread_mutex_unlock(&k->lock);
			break;
		}
		size_t at = k->head;
		size_t n = k->count;
		if (n > SEND_CHUNK)
			n = SEND_CHUNK;
		if (n > RING_SIZE - at)
			n = RING_SIZE - at;
		int fd = k->client;
		pthread_mutex_unlock(&k->lock);

		/* The USB thread only writes past head + count: these bytes stay put. */
		size_t sent = 0;
		while (sent < n) {
			ssize_t w = send(fd, k->ring + at + sent, n - sent, MSG_NOSIGNAL);
			if (w < 0 && errno == EINTR)
				continue;
			if (w <= 0)
				break;
			sent += (size_t)w;
		}

		pthread_mutex_lock(&k->lock);
		k->head = (k->head + n) % RING_SIZE;
		k->count -= n;
		pthread_mutex_unlock(&k->lock);
		if (sent < n) {
			hang_up(k);
			break;
		}
	}
	return NULL;
}

static int receive_all(int fd, uint8_t *buf, size_t len)
{
	size_t got = 0;
	while (got < len) {
		ssize_t r = recv(fd, buf + got, len - got, 0);
		if (r < 0 && errno == EINTR)
			continue;
		if (r <= 0)
			return -1;
		got += (size_t)r;
	}
	return 0;
}

/* The rtl_tcp commands: one byte of code, a big-endian 32-bit parameter. */
static void command(struct key *k, uint8_t code, uint32_t param)
{
	rtlsdr_dev_t *dev = k->dev;
	int r = 0;

	switch (code) {
	case 0x01: r = rtlsdr_set_center_freq(dev, param); break;
	case 0x02: r = rtlsdr_set_sample_rate(dev, param); break;
	case 0x03: r = rtlsdr_set_tuner_gain_mode(dev, (int)param); break;
	case 0x04: r = rtlsdr_set_tuner_gain(dev, (int)param); break;
	case 0x05: r = rtlsdr_set_freq_correction(dev, (int)param); break;
	case 0x08: r = rtlsdr_set_agc_mode(dev, (int)param); break;
	case 0x09: r = rtlsdr_set_direct_sampling(dev, (int)param); break;
	case 0x0a: r = rtlsdr_set_offset_tuning(dev, (int)param); break;
	case 0x0d: {
		int gains[64];
		int count = rtlsdr_get_tuner_gains(dev, NULL);
		if (count > 0 && count <= 64 && param < (uint32_t)count) {
			rtlsdr_get_tuner_gains(dev, gains);
			r = rtlsdr_set_tuner_gain(dev, gains[param]);
		}
		break;
	}
	case 0x0e: r = rtlsdr_set_bias_tee(dev, (int)param); break;
	default: break;
	}
	/* -2: a correction already in place. Anything else is worth a line in the log. */
	if (r < 0 && !(code == 0x05 && r == -2))
		LOGW("command 0x%02x (%u) failed: %d", code, param, r);
}

static void serve(struct key *k, int fd)
{
	int one = 1;
	int size = 1 << 20;
	setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, &one, sizeof(one));
	setsockopt(fd, SOL_SOCKET, SO_SNDBUF, &size, sizeof(size));

	/* The secret first, and soon: a client that sends nothing does not hold the key. */
	struct timeval soon = { 2, 0 };
	struct timeval never = { 0, 0 };
	uint8_t shown[TOKEN_BYTES];
	uint8_t wrong = 0;
	setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &soon, sizeof(soon));
	if (receive_all(fd, shown, sizeof(shown)) != 0)
		return;
	for (size_t n = 0; n < sizeof(shown); n++)
		wrong |= (uint8_t)(shown[n] ^ k->token[n]);
	if (wrong) {
		LOGW("a client without the secret was turned away");
		return;
	}
	setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &never, sizeof(never));

	int gains = rtlsdr_get_tuner_gains(k->dev, NULL);
	uint32_t header[3];
	memcpy(header, "RTL0", 4);
	header[1] = htonl((uint32_t)rtlsdr_get_tuner_type(k->dev));
	header[2] = htonl((uint32_t)(gains > 0 ? gains : 0));
	if (send(fd, header, sizeof(header), MSG_NOSIGNAL) != (ssize_t)sizeof(header))
		return;

	pthread_mutex_lock(&k->lock);
	k->head = 0;
	k->count = 0;
	k->dropped = 0;
	k->streaming = 1;
	pthread_mutex_unlock(&k->lock);

	rtlsdr_reset_buffer(k->dev);
	pthread_t usb, sender;
	int usb_started = pthread_create(&usb, NULL, usb_thread, k) == 0;
	int sender_started = pthread_create(&sender, NULL, send_thread, k) == 0;

	uint8_t msg[5];
	while (usb_started && sender_started && receive_all(fd, msg, sizeof(msg)) == 0) {
		uint32_t param = ((uint32_t)msg[1] << 24) | ((uint32_t)msg[2] << 16) | ((uint32_t)msg[3] << 8) | msg[4];
		command(k, msg[0], param);
	}

	pthread_mutex_lock(&k->lock);
	k->streaming = 0;
	unsigned long dropped = k->dropped;
	pthread_cond_broadcast(&k->ready);
	pthread_mutex_unlock(&k->lock);
	/* The callback cancels too: the read may not have started yet when this is asked. */
	rtlsdr_cancel_async(k->dev);
	shutdown(fd, SHUT_RDWR);
	if (usb_started)
		pthread_join(usb, NULL);
	if (sender_started)
		pthread_join(sender, NULL);
	if (dropped)
		LOGW("%lu USB buffers dropped: the receiver fell behind", dropped);
}

static void *server_thread(void *arg)
{
	struct key *k = arg;

	for (;;) {
		int fd = accept(k->listener, NULL, NULL);
		pthread_mutex_lock(&k->lock);
		int stop = k->stop;
		if (fd >= 0 && !stop)
			k->client = fd;
		pthread_mutex_unlock(&k->lock);
		if (stop) {
			if (fd >= 0)
				close(fd);
			break;
		}
		if (fd < 0) {
			if (errno == EINTR || errno == ECONNABORTED)
				continue;
			break;
		}
		serve(k, fd);
		pthread_mutex_lock(&k->lock);
		k->client = -1;
		pthread_mutex_unlock(&k->lock);
		close(fd);
	}
	return NULL;
}

static void destroy(struct key *k)
{
	pthread_mutex_lock(&k->lock);
	k->stop = 1;
	if (k->client >= 0)
		shutdown(k->client, SHUT_RDWR);
	pthread_mutex_unlock(&k->lock);
	/* Wakes accept(). */
	shutdown(k->listener, SHUT_RDWR);
	pthread_join(k->server, NULL);
	close(k->listener);
	/* The driver leaves the antenna power as it is when it closes: off, so that an
	 * antenna swapped for a passive one does not find 4.5 V on the socket. */
	rtlsdr_set_bias_tee(k->dev, 0);
	rtlsdr_close(k->dev);
	pthread_cond_destroy(&k->ready);
	pthread_mutex_destroy(&k->lock);
	free(k->ring);
	free(k);
}

static int listen_on_loopback(int *port)
{
	int fd = socket(AF_INET, SOCK_STREAM, 0);
	if (fd < 0)
		return -1;
	struct sockaddr_in addr;
	memset(&addr, 0, sizeof(addr));
	addr.sin_family = AF_INET;
	addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
	addr.sin_port = 0;
	socklen_t len = sizeof(addr);
	if (bind(fd, (struct sockaddr *)&addr, sizeof(addr)) < 0 || listen(fd, 1) < 0 ||
	    getsockname(fd, (struct sockaddr *)&addr, &len) < 0) {
		close(fd);
		return -1;
	}
	*port = ntohs(addr.sin_port);
	return fd;
}

/*
 * Opens the key behind [fd] and serves it to the clients that send [token] first. The port to
 * connect to, or a negative error.
 */
JNIEXPORT jint JNICALL
Java_io_github_usernamealreadytakensht_radio_sdr_NativeKey_open(JNIEnv *env, jobject thiz, jint fd, jbyteArray token)
{
	(void)thiz;
	if (!token || (*env)->GetArrayLength(env, token) != TOKEN_BYTES)
		return ERR_SOCKET;
	pthread_mutex_lock(&g_lock);
	if (g_key) {
		destroy(g_key);
		g_key = NULL;
	}

	struct key *k = calloc(1, sizeof(*k));
	uint8_t *ring = malloc(RING_SIZE);
	if (!k || !ring) {
		free(k);
		free(ring);
		pthread_mutex_unlock(&g_lock);
		return ERR_MEMORY;
	}
	k->ring = ring;
	k->client = -1;
	(*env)->GetByteArrayRegion(env, token, 0, TOKEN_BYTES, (jbyte *)k->token);

	int r = rtlsdr_open_sys_dev(&k->dev, (intptr_t)fd);
	if (r < 0 || !k->dev) {
		LOGW("could not open the key: %d", r);
		free(ring);
		free(k);
		pthread_mutex_unlock(&g_lock);
		return r < 0 && r > ERR_SOCKET ? r : -1;
	}

	k->listener = listen_on_loopback(&k->port);
	if (k->listener < 0) {
		rtlsdr_close(k->dev);
		free(ring);
		free(k);
		pthread_mutex_unlock(&g_lock);
		return ERR_SOCKET;
	}
	pthread_mutex_init(&k->lock, NULL);
	pthread_cond_init(&k->ready, NULL);
	if (pthread_create(&k->server, NULL, server_thread, k) != 0) {
		close(k->listener);
		rtlsdr_close(k->dev);
		pthread_cond_destroy(&k->ready);
		pthread_mutex_destroy(&k->lock);
		free(ring);
		free(k);
		pthread_mutex_unlock(&g_lock);
		return ERR_SOCKET;
	}
	g_key = k;
	int port = k->port;
	LOGI("key open, tuner %d, port %d", (int)rtlsdr_get_tuner_type(k->dev), port);
	pthread_mutex_unlock(&g_lock);
	return port;
}

/* Whether a key is open and still answers. */
JNIEXPORT jboolean JNICALL
Java_io_github_usernamealreadytakensht_radio_sdr_NativeKey_alive(JNIEnv *env, jobject thiz)
{
	(void)env;
	(void)thiz;
	jboolean alive = JNI_FALSE;
	pthread_mutex_lock(&g_lock);
	if (g_key) {
		pthread_mutex_lock(&g_key->lock);
		alive = g_key->lost ? JNI_FALSE : JNI_TRUE;
		pthread_mutex_unlock(&g_key->lock);
	}
	pthread_mutex_unlock(&g_lock);
	return alive;
}

/* Stops serving and lets go of the key; the file descriptor stays the caller's to close. */
JNIEXPORT void JNICALL
Java_io_github_usernamealreadytakensht_radio_sdr_NativeKey_close(JNIEnv *env, jobject thiz)
{
	(void)env;
	(void)thiz;
	pthread_mutex_lock(&g_lock);
	if (g_key) {
		destroy(g_key);
		g_key = NULL;
	}
	pthread_mutex_unlock(&g_lock);
}
