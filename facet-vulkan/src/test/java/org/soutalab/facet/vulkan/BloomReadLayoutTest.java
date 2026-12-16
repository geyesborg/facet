package org.soutalab.facet.vulkan;

import java.lang.reflect.Proxy;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;

class BloomReadLayoutTest {
    private static final class LayoutRequested extends RuntimeException {}

    @Test
    void censusReadConsultsFrameOwnerBeforeRecordingTransfer() {
        FrameImageTarget target = (FrameImageTarget) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{FrameImageTarget.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "colorImage" -> 0x22L;
                    // Stop at the layout query so no Vulkan device is needed.
                    case "colorImageLayout" -> throw new LayoutRequested();
                    default -> throw new AssertionError(method);
                });
        TextureCopyService.Host host = (TextureCopyService.Host) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{TextureCopyService.Host.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("frameTarget")) {
                        return target;
                    }
                    throw new AssertionError(method);
                });
        TextureCopyService service = new TextureCopyService(host);
        assertThrows(LayoutRequested.class, () -> service.readImageRectangle(0x22L, 0, 0, 256, 256));
    }
}
