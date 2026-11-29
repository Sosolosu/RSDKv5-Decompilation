#include <atomic>

using namespace RSDK;

uint64_t connectedAxis = 0;

// ---------------------------------------------------------------------------
// On-screen (virtual) gamepad
// ---------------------------------------------------------------------------
// The overlay lives in Java (TouchControlsView) and calls SetVirtualInputMask from the UI thread,
// the engine thread reads it once per frame in InputDeviceVirtual::UpdateInput.
static std::atomic<int32> virtualInputMask(0);
static bool32 virtualDeviceInitialized = false; // set after the first Paddleboat update

static uint32 GetVirtualDeviceID()
{
    static uint32 id = 0;
    if (!id) {
        char idBuffer[0x20];
        sprintf_s(idBuffer, sizeof(idBuffer), "%s", "PDBVirtualPad");
        GenerateHashCRC(&id, idBuffer);
    }
    return id;
}

// true if any engine input device other than the on-screen pad is registered (i.e. a real gamepad)
static bool32 HasPhysicalInputDevice()
{
    for (int32 i = 0; i < inputDeviceCount; ++i) {
        if (inputDeviceList[i] && inputDeviceList[i]->active && inputDeviceList[i]->id != GetVirtualDeviceID())
            return true;
    }
    return false;
}

// Frees every player slot bound to the given device id so the engine auto-assigns it to whatever device is available next
// (otherwise the slot would keep pointing at a removed device and player 1 would have no input)
static void ReleaseInputSlots(uint32 deviceID)
{
    for (int32 i = 0; i < PLAYER_COUNT; ++i) {
        if (inputSlots[i] == (int32)deviceID) {
            inputSlots[i]       = INPUT_AUTOASSIGN;
            inputSlotDevices[i] = NULL;
        }
    }
}

void RSDK::SKU::SetVirtualInputMask(int32 mask) { virtualInputMask.store(mask, std::memory_order_relaxed); }

void RSDK::SKU::InputDeviceVirtual::UpdateInput()
{
    int32 mask    = virtualInputMask.load(std::memory_order_relaxed);
    int32 pressed = mask & ~this->prevButtons; // buttons that went down this frame
    this->prevButtons = mask;
    this->buttons     = mask;

    if (pressed)
        this->inactiveTimer[0] = 0;
    else
        ++this->inactiveTimer[0];

    if (pressed & (VIRTUAL_A | VIRTUAL_START))
        this->inactiveTimer[1] = 0;
    else
        ++this->inactiveTimer[1];

    this->anyPress = pressed != 0;

    this->ProcessInput(CONT_ANY);
}

void RSDK::SKU::InputDeviceVirtual::ProcessInput(int32 controllerID)
{
    controller[controllerID].keyUp.press |= (this->buttons & VIRTUAL_UP) != 0;
    controller[controllerID].keyDown.press |= (this->buttons & VIRTUAL_DOWN) != 0;
    controller[controllerID].keyLeft.press |= (this->buttons & VIRTUAL_LEFT) != 0;
    controller[controllerID].keyRight.press |= (this->buttons & VIRTUAL_RIGHT) != 0;
    controller[controllerID].keyA.press |= (this->buttons & VIRTUAL_A) != 0;
    controller[controllerID].keyB.press |= (this->buttons & VIRTUAL_B) != 0;
    controller[controllerID].keyX.press |= (this->buttons & VIRTUAL_X) != 0;
    controller[controllerID].keyY.press |= (this->buttons & VIRTUAL_Y) != 0;
    controller[controllerID].keyStart.press |= (this->buttons & VIRTUAL_START) != 0;
}

void RSDK::SKU::InputDeviceVirtual::CloseDevice()
{
    this->active     = false;
    this->isAssigned = false;
    this->buttons     = 0;
    this->prevButtons = 0;
}

RSDK::SKU::InputDeviceVirtual *RSDK::SKU::InitVirtualInputDevice()
{
    uint32 id = GetVirtualDeviceID();

    // already registered
    InputDevice *existing = InputDeviceFromID(id);
    if (existing)
        return (InputDeviceVirtual *)existing;

    if (inputDeviceCount >= INPUTDEVICE_COUNT)
        return NULL;

    if (inputDeviceList[inputDeviceCount] && inputDeviceList[inputDeviceCount]->active)
        return NULL;

    if (inputDeviceList[inputDeviceCount])
        delete inputDeviceList[inputDeviceCount];

    inputDeviceList[inputDeviceCount] = new InputDeviceVirtual();

    InputDeviceVirtual *device = (InputDeviceVirtual *)inputDeviceList[inputDeviceCount];

    device->active      = true;
    device->disabled    = false;
    device->gamepadType = (DEVICE_API_PDBOAT << 16) | (DEVICE_TYPE_CONTROLLER << 8) | (DEVICE_XBOX << 0);
    device->id          = id;

    for (int32 i = 0; i < PLAYER_COUNT; ++i) {
        if (inputSlots[i] == id) {
            inputSlotDevices[i] = device;
            device->isAssigned  = true;
        }
    }

    inputDeviceCount++;

    SetVirtualControlsVisible(true);
    return device;
}

void RSDK::SKU::RemoveVirtualInputDevice()
{
    InputDevice *device = InputDeviceFromID(GetVirtualDeviceID());
    if (device)
        RemoveInputDevice(device);

    virtualInputMask.store(0, std::memory_order_relaxed);
    SetVirtualControlsVisible(false);
}

void RSDK::SKU::InputDevicePaddleboat::UpdateInput()
{
    Paddleboat_Controller_Data *inputState = &this->inputState[this->activeState];
    if (Paddleboat_getControllerData(controllerID, inputState) == PADDLEBOAT_NO_ERROR) {
        this->activeState ^= 1;
        int32 changedButtons = ~this->inputState[activeState].buttonsDown & (this->inputState[activeState].buttonsDown ^ inputState->buttonsDown);

        if (changedButtons)
            this->inactiveTimer[0] = 0;
        else
            ++this->inactiveTimer[0];

        if ((changedButtons & PADDLEBOAT_BUTTON_A) || (changedButtons & PADDLEBOAT_BUTTON_START))
            this->inactiveTimer[1] = 0;
        else
            ++this->inactiveTimer[1];

        this->anyPress = changedButtons || (inputState->leftStick.stickX != this->inputState[activeState].leftStick.stickX)
                         || (inputState->leftStick.stickY != this->inputState[activeState].leftStick.stickY)
                         || (inputState->rightStick.stickX != this->inputState[activeState].rightStick.stickX)
                         || (inputState->rightStick.stickY != this->inputState[activeState].rightStick.stickY);

        this->stateUp       = (inputState->buttonsDown & PADDLEBOAT_BUTTON_DPAD_UP) != 0;
        this->stateDown     = (inputState->buttonsDown & PADDLEBOAT_BUTTON_DPAD_DOWN) != 0;
        this->stateLeft     = (inputState->buttonsDown & PADDLEBOAT_BUTTON_DPAD_LEFT) != 0;
        this->stateRight    = (inputState->buttonsDown & PADDLEBOAT_BUTTON_DPAD_RIGHT) != 0;
        this->stateA        = (inputState->buttonsDown & PADDLEBOAT_BUTTON_A) != 0;
        this->stateB        = (inputState->buttonsDown & PADDLEBOAT_BUTTON_B) != 0;
        this->stateX        = (inputState->buttonsDown & PADDLEBOAT_BUTTON_X) != 0;
        this->stateY        = (inputState->buttonsDown & PADDLEBOAT_BUTTON_Y) != 0;
        this->stateStart    = (inputState->buttonsDown & PADDLEBOAT_BUTTON_START) != 0;
        this->stateSelect   = (inputState->buttonsDown & PADDLEBOAT_BUTTON_SELECT) != 0;
        this->stateBumper_L = (inputState->buttonsDown & PADDLEBOAT_BUTTON_L1) != 0;
        this->stateBumper_R = (inputState->buttonsDown & PADDLEBOAT_BUTTON_R1) != 0;
        this->stateStick_L  = (inputState->buttonsDown & PADDLEBOAT_BUTTON_L3) != 0;
        this->stateStick_R  = (inputState->buttonsDown & PADDLEBOAT_BUTTON_R3) != 0;

        // this is copied directly from xinputs but making their constants relative to 0 to 1 or -1 to 1
        // constants are just scalled to what they are in the original bc neither me or rdc currently knows how it works

        this->hDelta_L = inputState->leftStick.stickX;
        this->vDelta_L = inputState->leftStick.stickY;

        float div      = sqrtf((this->hDelta_L * this->hDelta_L) + (this->vDelta_L * this->vDelta_L));
        this->hDelta_L = this->hDelta_L / div;
        this->vDelta_L = this->vDelta_L / div;
        if (div <= (7864.0 / 32767.0)) {
            this->hDelta_L = 0.0;
            this->vDelta_L = 0.0;
        }
        else {
            this->hDelta_L = this->hDelta_L * ((fminf(1.0, div) - (7864.0 / 32767.0)) / (24903.0 / 32767.0));
            this->vDelta_L = this->vDelta_L * ((fminf(1.0, div) - (7864.0 / 32767.0)) / (24903.0 / 32767.0));
        }

        this->hDelta_R = inputState->rightStick.stickX;
        this->vDelta_R = inputState->rightStick.stickY;

        div            = sqrtf((this->hDelta_R * this->hDelta_R) + (this->vDelta_R * this->vDelta_R));
        this->hDelta_R = this->hDelta_R / div;
        this->vDelta_R = this->vDelta_R / div;
        if (div <= (7864.0 / 32767.0)) {
            this->hDelta_R = 0.0;
            this->vDelta_R = 0.0;
        }
        else {
            this->hDelta_R = this->hDelta_R * ((fminf(1.0, div) - (7864.0 / 32767.0)) / (24903.0 / 32767.0));
            this->vDelta_R = this->vDelta_R * ((fminf(1.0, div) - (7864.0 / 32767.0)) / (24903.0 / 32767.0));
        }

        this->deltaBumper_L = this->stateBumper_L ? 1.0 : 0.0;

        this->deltaTrigger_L = inputState->triggerL2;
        if (this->deltaTrigger_L <= (30.0 / 255.0))
            this->deltaTrigger_L = 0.0;
        else
            this->deltaTrigger_L = (this->deltaTrigger_L - (30.0 / 255.0)) / (225.0 / 255.0);

        this->deltaBumper_R = this->stateBumper_R ? 1.0 : 0.0;

        this->deltaTrigger_R = inputState->triggerR2;
        if (this->deltaTrigger_R <= (30.0 / 255.0))
            this->deltaTrigger_R = 0.0;
        else
            this->deltaTrigger_R = (this->deltaTrigger_R - (30.0 / 255.0)) / (225.0 / 255.0);
    }
    this->ProcessInput(CONT_ANY);
}

void RSDK::SKU::InputDevicePaddleboat::ProcessInput(int32 controllerID)
{
    controller[controllerID].keyUp.press |= this->stateUp;
    controller[controllerID].keyDown.press |= this->stateDown;
    controller[controllerID].keyLeft.press |= this->stateLeft;
    controller[controllerID].keyRight.press |= this->stateRight;
    controller[controllerID].keyA.press |= this->stateA;
    controller[controllerID].keyB.press |= this->stateB;
    controller[controllerID].keyX.press |= this->stateX;
    controller[controllerID].keyY.press |= this->stateY;
    controller[controllerID].keyStart.press |= this->stateStart;
    controller[controllerID].keySelect.press |= this->stateSelect;

#if RETRO_REV02
    stickL[controllerID].keyStick.press |= this->stateStick_L;
    stickL[controllerID].hDelta = this->hDelta_L;
    stickL[controllerID].vDelta = this->vDelta_L;
    stickL[controllerID].keyUp.press |= this->vDelta_L > INPUT_DEADZONE;
    stickL[controllerID].keyDown.press |= this->vDelta_L < -INPUT_DEADZONE;
    stickL[controllerID].keyLeft.press |= this->hDelta_L < -INPUT_DEADZONE;
    stickL[controllerID].keyRight.press |= this->hDelta_L > INPUT_DEADZONE;

    stickR[controllerID].keyStick.press |= this->stateStick_R;
    stickR[controllerID].hDelta = this->hDelta_R;
    stickR[controllerID].vDelta = this->vDelta_R;
    stickR[controllerID].keyUp.press |= this->vDelta_R > INPUT_DEADZONE;
    stickR[controllerID].keyDown.press |= this->vDelta_R < -INPUT_DEADZONE;
    stickR[controllerID].keyLeft.press |= this->hDelta_R < -INPUT_DEADZONE;
    stickR[controllerID].keyRight.press |= this->hDelta_R > INPUT_DEADZONE;

    triggerL[controllerID].keyBumper.press |= this->stateBumper_L;
    triggerL[controllerID].bumperDelta  = this->deltaBumper_L;
    triggerL[controllerID].triggerDelta = this->deltaTrigger_L;

    triggerR[controllerID].keyBumper.press |= this->stateBumper_R;
    triggerR[controllerID].bumperDelta  = this->deltaBumper_R;
    triggerR[controllerID].triggerDelta = this->deltaTrigger_R;
#else
    controller[controllerID].keyStickL.press |= this->stateStick_L;
    stickL[controllerID].hDeltaL = this->hDelta_L;
    stickL[controllerID].vDeltaL = this->vDelta_L;

    stickL[controllerID].keyUp.press |= this->vDelta_L > INPUT_DEADZONE;
    stickL[controllerID].keyDown.press |= this->vDelta_L < -INPUT_DEADZONE;
    stickL[controllerID].keyLeft.press |= this->hDelta_L < -INPUT_DEADZONE;
    stickL[controllerID].keyRight.press |= this->hDelta_L > INPUT_DEADZONE;

    controller[controllerID].keyStickR.press |= this->stateStick_R;
    stickL[controllerID].hDeltaL = this->hDelta_R;
    stickL[controllerID].vDeltaL = this->vDelta_R;

    controller[controllerID].keyBumperL.press |= this->stateBumper_L;
    stickL[controllerID].deadzone      = this->deltaBumper_L;
    stickL[controllerID].triggerDeltaL = this->deltaTrigger_L;

    controller[controllerID].keyBumperR.press |= this->stateBumper_R;
    stickL[controllerID].triggerDeltaR = this->deltaTrigger_R;
#endif
}

void RSDK::SKU::InputDevicePaddleboat::CloseDevice()
{
    this->active       = false;
    this->isAssigned   = false;
    this->controllerID = PADDLEBOAT_MAX_CONTROLLERS;
    GameActivityPointerAxes_disableAxis(controllerID);
}

RSDK::SKU::InputDevicePaddleboat *RSDK::SKU::InitPaddleboatInputDevice(uint32 id, uint8 controllerID)
{
    if (inputDeviceCount >= INPUTDEVICE_COUNT)
        return NULL;

    if (inputDeviceList[inputDeviceCount] && inputDeviceList[inputDeviceCount]->active)
        return NULL;

    if (inputDeviceList[inputDeviceCount])
        delete inputDeviceList[inputDeviceCount];

    inputDeviceList[inputDeviceCount] = new InputDevicePaddleboat();

    InputDevicePaddleboat *device = (InputDevicePaddleboat *)inputDeviceList[inputDeviceCount];

    device->controllerID = controllerID;
    GameActivityPointerAxes_enableAxis(controllerID);

    uint8 controllerType = DEVICE_XBOX;

    Paddleboat_Controller_Info info;
    Paddleboat_getControllerInfo(controllerID, &info);

    Paddleboat_ControllerButtonLayout layout = (Paddleboat_ControllerButtonLayout)(info.controllerFlags & PADDLEBOAT_CONTROLLER_LAYOUT_MASK);

    if (layout == PADDLEBOAT_CONTROLLER_LAYOUT_SHAPES)
        controllerType = DEVICE_PS4;
    else if (layout == PADDLEBOAT_CONTROLLER_LAYOUT_REVERSE)
        controllerType = DEVICE_SWITCH_PRO;

    if (controllerType == DEVICE_XBOX) {
        // extra fine tuning
        char name[0x100];
        Paddleboat_getControllerName(controllerID, 0x100, name);
        if (strstr(name, "Xbox"))
            controllerType = DEVICE_XBOX;
        else if (strstr(name, "Saturn"))
            controllerType = DEVICE_SATURN;
    }

    device->active      = true;
    device->disabled    = false;
    device->gamepadType = (DEVICE_API_PDBOAT << 16) | (DEVICE_TYPE_CONTROLLER << 8) | (controllerType << 0);
    device->id          = id;

    for (int32 i = 0; i < PLAYER_COUNT; ++i) {
        if (inputSlots[i] == id) {
            inputSlotDevices[i] = device;
            device->isAssigned  = true;
        }
    }

    inputDeviceCount++;
    return device;
}

void RSDK::SKU::PaddleboatStatusCallback(const int32 jid, const Paddleboat_ControllerStatus status, void *data)
{
    (void)data;

    uint32 hash;
    char idBuffer[0x20];
    sprintf_s(idBuffer, sizeof(idBuffer), "%s%d", "PDBDevice", jid);
    GenerateHashCRC(&hash, idBuffer);

    PrintLog(PRINT_NORMAL, "callback %d %s", status, idBuffer);

    if (status == PADDLEBOAT_CONTROLLER_JUST_CONNECTED) {
        // a real controller wins over the on-screen one
        ReleaseInputSlots(GetVirtualDeviceID());
        SKU::RemoveVirtualInputDevice();
        SKU::InitPaddleboatInputDevice(hash, jid);
    }
    else {
        RemoveInputDevice(InputDeviceFromID(hash));

        // last physical controller gone -> bring the on-screen controls back and hand them the freed slots
        if (virtualDeviceInitialized && !HasPhysicalInputDevice()) {
            ReleaseInputSlots(hash);
            SKU::InitVirtualInputDevice();
        }
    }
}

void RSDK::SKU::ProcessPaddleboatInputDevices()
{
    // connect/disconnect controllers
    Paddleboat_update(GetJNISetup()->env);

    // the first update reports controllers that were already connected at launch, so only now do we
    // know whether the on-screen controls are needed (avoids a "controller disconnected" flash for pad users)
    if (!virtualDeviceInitialized) {
        virtualDeviceInitialized = true;
        if (!HasPhysicalInputDevice())
            SKU::InitVirtualInputDevice();
    }
}

void RSDK::SKU::InitPaddleboatInputAPI()
{
    // Paddleboat_init(GetJNISetup()->env, GetJNISetup()->thiz);

    Paddleboat_setControllerStatusCallback(SKU::PaddleboatStatusCallback, NULL);

    // TODO: connect existing controllers
}