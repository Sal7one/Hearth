// The create-device and device-fault lines below are the patch context from
// handy-computer/transcribe.cpp at fcdf11ce393741db1bf7a84c9d3b6d74c6684866.
#include <cstdio>
#include <cstring>
#include <string>

namespace {
struct DeviceCreateInfo {
    void setPNext(void *) {}
};
int logical_device;
struct PhysicalDevice {
    int *createDevice(const DeviceCreateInfo &) { return &logical_device; }
};
using PFN_vkGetDeviceFaultInfoEXT = void (*)();
struct Device {
    PhysicalDevice physical_device;
    int *device = nullptr;
    bool buffer_device_address = false;
    bool device_fault = false;
    PFN_vkGetDeviceFaultInfoEXT pfn_vkGetDeviceFaultInfoEXT = nullptr;
    std::string name = "Vulkan0";
};

bool entry_point_present;
int device_lookups;
bool lookup_valid;
int warnings;

void entry_point() {}

auto vkGetDeviceProcAddr(int *handle, const char *name) -> void (*)() {
    ++device_lookups;
    lookup_valid = lookup_valid && handle == &logical_device &&
                   std::strcmp(name, "vkGetBufferDeviceAddress") == 0;
    return entry_point_present ? entry_point : nullptr;
}

#define GGML_LOG_WARN(...) (++warnings)

// CMake applies the production patch here before compiling this fixture.
void create_device(Device *device) {
        DeviceCreateInfo device_create_info;
        int device_features2;
        device_create_info.setPNext(&device_features2);
        device->device = device->physical_device.createDevice(device_create_info);

        if (device->device_fault) {
            device->pfn_vkGetDeviceFaultInfoEXT = (PFN_vkGetDeviceFaultInfoEXT)
                vkGetDeviceProcAddr(device->device, "vkGetDeviceFaultInfoEXT");
        }
}

bool check(bool advertised, bool present, bool enabled, int expected_lookups, int expected_warnings) {
    Device device;
    device.buffer_device_address = advertised;
    entry_point_present = present;
    device_lookups = warnings = 0;
    lookup_valid = true;
    create_device(&device);
    if (device.buffer_device_address != enabled || device_lookups != expected_lookups ||
        warnings != expected_warnings || !lookup_valid) {
        std::fprintf(stderr, "BDA advertised=%d present=%d: enabled=%d lookups=%d warnings=%d valid=%d\n",
                     advertised, present, device.buffer_device_address, device_lookups, warnings, lookup_valid);
        return false;
    }
    return true;
}
}  // namespace

int main() {
    const bool missing = check(true, false, false, 1, 1);
    const bool present = check(true, true, true, 1, 0);
    const bool unadvertised = check(false, true, false, 0, 0);
    return missing && present && unadvertised ? 0 : 1;
}
