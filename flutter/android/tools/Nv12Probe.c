#include <stdio.h>
#include <string.h>
#include <libavcodec/avcodec.h>
#include <libavutil/opt.h>

int main(int argc, char **argv) {
    if (argc != 3) return 1;
    const AVCodec *codec = avcodec_find_encoder_by_name(argv[1]);
    if (!codec) return 2;
    AVCodecContext *enc = avcodec_alloc_context3(codec);
    enc->width = 1080;
    enc->height = 2160;
    enc->time_base = (AVRational){1, 30};
    enc->framerate = (AVRational){30, 1};
    enc->bit_rate = 6000000;
    enc->pix_fmt = AV_PIX_FMT_NV12;
    enc->gop_size = 60;
    if (av_opt_set(enc->priv_data, "codec_name", argv[2], 0) < 0 ||
        avcodec_open2(enc, codec, NULL) < 0) return 3;
    AVFrame *frame = av_frame_alloc();
    frame->width = enc->width;
    frame->height = enc->height;
    frame->format = enc->pix_fmt;
    if (av_frame_get_buffer(frame, 32) < 0) return 4;
    for (int y = 0; y < frame->height; y++) {
        uint8_t *row = frame->data[0] + y * frame->linesize[0];
        memset(row, 32, 544);
        memset(row + 544, 220, frame->width - 544);
    }
    for (int y = 0; y < frame->height / 2; y++)
        memset(frame->data[1] + y * frame->linesize[1], 128, frame->width);
    AVPacket *pkt = av_packet_alloc();
    for (int i = 0; i <= 3; i++) {
        frame->pts = i;
        if (avcodec_send_frame(enc, i == 3 ? NULL : frame) < 0) return 5;
        int ret;
        while ((ret = avcodec_receive_packet(enc, pkt)) == 0) {
            if (fwrite(pkt->data, 1, pkt->size, stdout) != pkt->size) return 6;
            av_packet_unref(pkt);
        }
        if (ret != AVERROR(EAGAIN) && ret != AVERROR_EOF) return 7;
    }
    av_packet_free(&pkt);
    av_frame_free(&frame);
    avcodec_free_context(&enc);
    return 0;
}
