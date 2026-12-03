// Experimental Native macOS Touch Bar Mirror Bridge (LOY_EXPERIMENTAL_NATIVE_TOUCHBAR=1)
// Streams live 2170x60 Apple Touch Bar frames as fast base64 JPEG JSON lines on stdout (~30fps)
// and injects normalized (0..1) touch events from stdin into DFRFoundation (requires Accessibility).
#import <Foundation/Foundation.h>
#import <AppKit/AppKit.h>
#import <ApplicationServices/ApplicationServices.h>
#import <CoreGraphics/CoreGraphics.h>
#import <IOSurface/IOSurface.h>
#import <dlfcn.h>
#import <signal.h>

static void *gStream = NULL;
static int32_t (*gStreamStop)(void *) = NULL;
static void (*gSetStatus)(int) = NULL;
static void handleSignal(int sig) {
    (void)sig;
    if (gStream && gStreamStop) gStreamStop(gStream);
    if (gSetStatus) gSetStatus(0);
    _exit(0);
}

typedef void (*DFRSetStatusFn)(int);
typedef CGSize (*DFRGetScreenSizeFn)(void);
typedef void (^StreamHandler)(int32_t status, uint64_t displayTime, IOSurfaceRef frameSurface, void *updateRef);
typedef void *(*SLSDFRDisplayStreamCreateFn)(void *, dispatch_queue_t, StreamHandler);
typedef int32_t (*StreamCtrlFn)(void *);
typedef BOOL (*PostTouchFn)(NSEventType type, NSPoint pt);

// On Macs without a physical Touch Bar (virtual DFR mode), ControlStrip's UI buttons
// (expand, close, sliders, Mission Control, Siri) work natively, while hardware HID
// keys (volume, mute, media, brightness) are ignored by macOS HID. Detect those
// specific ControlStrip buttons via Accessibility so the host can execute them natively.
static NSString *controlStripFallbackAction(NSPoint pt, CGSize dfrSize) {
    NSArray<NSRunningApplication *> *apps = [NSRunningApplication runningApplicationsWithBundleIdentifier:@"com.apple.controlstrip"];
    if (apps.count == 0) return nil;
    AXUIElementRef app = AXUIElementCreateApplication(apps[0].processIdentifier);
    if (!app) return nil;

    NSString *action = nil;
    CFTypeRef topChildren = NULL;
    if (AXUIElementCopyAttributeValue(app, kAXChildrenAttribute, &topChildren) == kAXErrorSuccess && topChildren) {
        NSArray *tops = (__bridge NSArray *)topChildren;
        if (tops.count == 1) {
            CFTypeRef sub = NULL;
            NSUInteger subCount = 0;
            if (AXUIElementCopyAttributeValue((__bridge AXUIElementRef)tops[0], kAXChildrenAttribute, &sub) == kAXErrorSuccess && sub) {
                subCount = [(__bridge NSArray *)sub count];
                CFRelease(sub);
            }
            if (subCount == 0) {
                // Expanded Control Strip (default Apple 14-button layout across 1085pt)
                double nx = dfrSize.width > 0 ? (pt.x / dfrSize.width) : 0.0;
                if      (nx >= 0.075 && nx < 0.145) action = @"bright_down";
                else if (nx >= 0.145 && nx < 0.215) action = @"bright_up";
                else if (nx >= 0.520 && nx < 0.588) action = @"media_prev";
                else if (nx >= 0.588 && nx < 0.655) action = @"media_play_pause";
                else if (nx >= 0.655 && nx < 0.720) action = @"media_next";
                else if (nx >= 0.720 && nx < 0.790) action = @"mute";
                else if (nx >= 0.790 && nx < 0.855) action = @"vol_down";
                else if (nx >= 0.855 && nx < 0.922) action = @"vol_up";
            }
        } else {
            // Collapsed Control Strip: check if tap hit the Mute button directly
            for (id topObj in tops) {
                CFTypeRef sub = NULL;
                if (AXUIElementCopyAttributeValue((__bridge AXUIElementRef)topObj, kAXChildrenAttribute, &sub) == kAXErrorSuccess && sub) {
                    for (id btnObj in (__bridge NSArray *)sub) {
                        AXUIElementRef btn = (__bridge AXUIElementRef)btnObj;
                        CFTypeRef idf = NULL, pos = NULL, sz = NULL;
                        AXUIElementCopyAttributeValue(btn, kAXIdentifierAttribute, &idf);
                        if (idf && [(__bridge NSString *)idf isEqualToString:@"com.apple.system.mute"]) {
                            AXUIElementCopyAttributeValue(btn, kAXPositionAttribute, &pos);
                            AXUIElementCopyAttributeValue(btn, kAXSizeAttribute, &sz);
                            CGPoint p = CGPointZero; CGSize s = CGSizeZero;
                            if (pos) AXValueGetValue(pos, kAXValueCGPointType, &p);
                            if (sz)  AXValueGetValue(sz,  kAXValueCGSizeType,  &s);
                            if (pt.x >= p.x && pt.x <= p.x + s.width) {
                                action = @"mute";
                            }
                            if (pos) CFRelease(pos);
                            if (sz)  CFRelease(sz);
                        }
                        if (idf) CFRelease(idf);
                        if (action) break;
                    }
                    CFRelease(sub);
                }
                if (action) break;
            }
        }
        CFRelease(topChildren);
    }
    CFRelease(app);
    return action;
}

int main(void) {
    @autoreleasepool {
        setvbuf(stdout, NULL, _IOLBF, 0);
        [NSApplication sharedApplication];

        void *dfr = dlopen("/System/Library/PrivateFrameworks/DFRFoundation.framework/DFRFoundation", RTLD_NOW);
        void *sky = dlopen("/System/Library/PrivateFrameworks/SkyLight.framework/SkyLight", RTLD_NOW);
        void *cg  = dlopen("/System/Library/Frameworks/CoreGraphics.framework/CoreGraphics", RTLD_NOW);
        if (!dfr || !sky || !cg) return 1;

        DFRSetStatusFn setStatus = (DFRSetStatusFn)dlsym(dfr, "DFRSetStatus");
        DFRGetScreenSizeFn getSize = (DFRGetScreenSizeFn)dlsym(dfr, "DFRGetScreenSize");
        SLSDFRDisplayStreamCreateFn createStream = (SLSDFRDisplayStreamCreateFn)dlsym(sky, "SLSDFRDisplayStreamCreate");
        StreamCtrlFn streamStart = (StreamCtrlFn)dlsym(cg, "CGDisplayStreamStart");
        StreamCtrlFn streamStop  = (StreamCtrlFn)dlsym(cg, "CGDisplayStreamStop");
        PostTouchFn postTouch    = (PostTouchFn)dlsym(dfr, "DFRFoundationPostEventWithMouseActivity");
        if (!setStatus || !getSize || !createStream || !streamStart || !streamStop) return 2;

        // Reset virtual DFR state cleanly in case a previous bridge was killed without streamStop
        setStatus(0);
        usleep(150000);
        setStatus(2);
        CGSize dfrSize = getSize();
        if (dfrSize.width < 100) dfrSize = CGSizeMake(1085, 30);

        __block uint64_t lastSentNs = 0;
        NSDictionary *jpgProps = @{ NSImageCompressionFactor: @0.80 };
        dispatch_queue_t q = dispatch_queue_create("loy.dfr.stream", DISPATCH_QUEUE_SERIAL);
        void *stream = createStream(NULL, q, ^(int32_t status, uint64_t displayTime, IOSurfaceRef frameSurface, void *updateRef) {
            if (status != 0 || !frameSurface) return;
            uint64_t nowNs = clock_gettime_nsec_np(CLOCK_UPTIME_RAW);
            if (nowNs - lastSentNs < 33000000ULL) return; // up to ~30 fps
            lastSentNs = nowNs;

            @autoreleasepool {
                IOSurfaceLock(frameSurface, kIOSurfaceLockReadOnly, NULL);
                size_t w = IOSurfaceGetWidth(frameSurface);
                size_t h = IOSurfaceGetHeight(frameSurface);
                size_t bpr = IOSurfaceGetBytesPerRow(frameSurface);
                void *base = IOSurfaceGetBaseAddress(frameSurface);
                CGColorSpaceRef cs = CGColorSpaceCreateDeviceRGB();
                CGContextRef ctx = CGBitmapContextCreate(base, w, h, 8, bpr, cs, kCGBitmapByteOrder32Little | kCGImageAlphaNoneSkipFirst);
                CGImageRef img = ctx ? CGBitmapContextCreateImage(ctx) : NULL;
                IOSurfaceUnlock(frameSurface, kIOSurfaceLockReadOnly, NULL);

                if (img) {
                    NSBitmapImageRep *rep = [[NSBitmapImageRep alloc] initWithCGImage:img];
                    NSData *jpg = [rep representationUsingType:NSBitmapImageFileTypeJPEG properties:jpgProps];
                    if (jpg) {
                        NSString *b64 = [jpg base64EncodedStringWithOptions:0];
                        int ax = AXIsProcessTrusted() ? 1 : 0;
                        printf("{\"w\":%zu,\"h\":%zu,\"ax\":%d,\"img\":\"%s\"}\n", w, h, ax, b64.UTF8String);
                    }
                    CGImageRelease(img);
                }
                if (ctx) CGContextRelease(ctx);
                CGColorSpaceRelease(cs);
            }
        });
        if (!stream || streamStart(stream) != 0) return 3;
        gStream = stream;
        gStreamStop = streamStop;
        gSetStatus = setStatus;
        signal(SIGTERM, handleSignal);
        signal(SIGINT, handleSignal);

        dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INTERACTIVE, 0), ^{
            char buf[512];
            double lastDownX = -1000.0;
            while (fgets(buf, sizeof(buf), stdin)) {
                @autoreleasepool {
                    NSData *d = [NSData dataWithBytes:buf length:strlen(buf)];
                    NSDictionary *j = [NSJSONSerialization JSONObjectWithData:d options:0 error:nil];
                    if (![j isKindOfClass:[NSDictionary class]] || !postTouch) continue;
                    NSString *phase = j[@"phase"];
                    double nx = [j[@"x"] doubleValue];
                    double ny = [j[@"y"] doubleValue];
                    if (nx < 0) nx = 0; if (nx > 1) nx = 1;
                    if (ny < 0) ny = 0; if (ny > 1) ny = 1;
                    // AppKit NSPoint y-axis is bottom-up (0..30)
                    NSPoint pt = NSMakePoint(nx * dfrSize.width, (1.0 - ny) * dfrSize.height);
                    BOOL isDown = [phase isEqualToString:@"down"];
                    BOOL isUp   = [phase isEqualToString:@"up"];
                    if (isDown) lastDownX = pt.x;
                    NSEventType evType = isDown ? NSEventTypeLeftMouseDown
                                       : ([phase isEqualToString:@"move"] ? NSEventTypeLeftMouseDragged : NSEventTypeLeftMouseUp);
                    NSString *fallback = (isUp && fabs(pt.x - lastDownX) < 20.0)
                        ? controlStripFallbackAction(pt, dfrSize)
                        : nil;
                    dispatch_async(dispatch_get_main_queue(), ^{
                        postTouch(evType, pt);
                        if (fallback) {
                            printf("{\"cs_action\":\"%s\"}\n", fallback.UTF8String);
                        }
                    });
                }
            }
            dispatch_async(dispatch_get_main_queue(), ^{
                streamStop(stream);
                exit(0);
            });
        });

        [[NSRunLoop currentRunLoop] run];
        return 0;
    }
}
