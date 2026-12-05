#ifndef UN1BOX_RECOVERY_TCPUSB_H
#define UN1BOX_RECOVERY_TCPUSB_H

#include <stddef.h>
#include <stdint.h>

struct urw_tcpusb {
    int fd;
    uint8_t address;
    uint32_t max_transaction;
};

int urw_tcpusb_hello(struct urw_tcpusb *usb, uint32_t timeout_ms);
int urw_tcpusb_packet(struct urw_tcpusb *usb, uint8_t endpoint, uint8_t flags,
                      uint8_t *data, uint16_t length, uint32_t timeout_ms,
                      size_t *transferred);
int urw_tcpusb_transfer(struct urw_tcpusb *usb, uint8_t endpoint,
                        uint8_t *data, uint16_t length, uint8_t flags,
                        uint32_t timeout_ms, size_t *transferred);
int urw_tcpusb_control(struct urw_tcpusb *usb, uint8_t kind, uint8_t request,
                       uint16_t value, uint16_t index, uint8_t *data,
                       uint16_t length, uint32_t timeout_ms,
                       size_t *transferred);
int urw_tcpusb_reset(struct urw_tcpusb *usb, uint32_t timeout_ms);
int urw_tcpusb_enumdone(struct urw_tcpusb *usb, uint32_t timeout_ms);

#endif
