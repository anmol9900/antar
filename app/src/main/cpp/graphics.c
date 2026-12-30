/* What the graphics chip and its driver call themselves. The driver holds the compiler that turns the engine's programs
 * into the chip's own code, so its version belongs in every report. */
#include <stdio.h>
#include <vulkan/vulkan.h>

#include "native.h"

#define V(x) VK_API_VERSION_MAJOR(x), VK_API_VERSION_MINOR(x), VK_API_VERSION_PATCH(x)

int graphics_facts(char *out, size_t size) {
    const VkApplicationInfo app = {.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO, .apiVersion = VK_API_VERSION_1_3};
    const VkInstanceCreateInfo info = {.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, .pApplicationInfo = &app};
    VkInstance instance;
    if (vkCreateInstance(&info, NULL, &instance) != VK_SUCCESS) return 0;
    VkPhysicalDevice chip;
    uint32_t n = 1;
    VkResult r = vkEnumeratePhysicalDevices(instance, &n, &chip);
    int found = (r == VK_SUCCESS || r == VK_INCOMPLETE) && n == 1;
    if (found) {
        VkPhysicalDeviceDriverProperties driver = {.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DRIVER_PROPERTIES};
        VkPhysicalDeviceProperties2 all = {.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2, .pNext = &driver};
        vkGetPhysicalDeviceProperties2(chip, &all);
        const VkPhysicalDeviceProperties *p = &all.properties;
        snprintf(out, size, "%s\n%u.%u.%u\n%u.%u.%u\n%s %s", p->deviceName, V(p->apiVersion), V(p->driverVersion),
                 driver.driverName, driver.driverInfo);
    }
    vkDestroyInstance(instance, NULL);
    return found;
}
