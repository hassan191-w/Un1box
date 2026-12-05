#ifndef UN1BOX_RECOVERY_TCPUSB_H
#define UN1BOX_RECOVERY_TCPUSB_H

#include <stddef.h>
#include <stdint.h>

#define URW_TCPUSB_NAK (-2)
#define URW_TCPUSB_IO_ERROR (-100)
#define URW_TCPUSB_TIMEOUT (-101)
#define URW_TCPUSB_DISCONNECTED (-102)

#define URW_USB_DEVICE_DESCRIPTOR_SIZE 18u
#define URW_USB_CONFIG_DESCRIPTOR_MAX 4096u
#define URW_USB_SERIAL_MAX 1024u

struct urw_usb_device_info {
    uint8_t descriptor[URW_USB_DEVICE_DESCRIPTOR_SIZE];
    uint16_t product_id;
    char serial[URW_USB_SERIAL_MAX];
};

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
int urw_tcpusb_device_descriptor(struct urw_tcpusb *usb, uint8_t descriptor[URW_USB_DEVICE_DESCRIPTOR_SIZE], uint32_t timeout_ms);
int urw_tcpusb_get_serial(struct urw_tcpusb *usb, const uint8_t descriptor[URW_USB_DEVICE_DESCRIPTOR_SIZE], char *serial, size_t serial_capacity, uint32_t timeout_ms);
int urw_tcpusb_configure(struct urw_tcpusb *usb, const uint8_t descriptor[URW_USB_DEVICE_DESCRIPTOR_SIZE], struct urw_usb_device_info *info, uint32_t timeout_ms);
int urw_tcpusb_start_device(struct urw_tcpusb *usb, struct urw_usb_device_info *info, uint32_t timeout_ms);
int urw_tcpusb_reset(struct urw_tcpusb *usb, uint32_t timeout_ms);
int urw_tcpusb_reset_and_enumdone(struct urw_tcpusb *usb, uint32_t timeout_ms);
int urw_tcpusb_enumdone(struct urw_tcpusb *usb, uint32_t timeout_ms);

#endif
