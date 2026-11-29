namespace SKU
{

struct InputDevicePaddleboat : InputDevice {
    void UpdateInput();
    void ProcessInput(int32 controllerID);
    void CloseDevice();

    Paddleboat_Controller_Data inputState[2];
    uint8 activeState;
    uint8 controllerID;

    uint8 stateUp;
    uint8 stateDown;
    uint8 stateLeft;
    uint8 stateRight;
    uint8 stateA;
    uint8 stateB;
    uint8 stateX;
    uint8 stateY;
    uint8 stateStart;
    uint8 stateSelect;
    uint8 stateBumper_L;
    uint8 stateBumper_R;
    uint8 stateStick_L;
    uint8 stateStick_R;
    float hDelta_L;
    float vDelta_L;
    float hDelta_R;
    float vDelta_R;
    float deltaBumper_L;
    float deltaTrigger_L;
    float deltaBumper_R;
    float deltaTrigger_R;
};

// Bit layout of the on-screen controller state sent from TouchControlsView.java.
// Keep these in sync with the VIRTUAL_* constants in that file.
enum VirtualInputMasks {
    VIRTUAL_UP    = 1 << 0,
    VIRTUAL_DOWN  = 1 << 1,
    VIRTUAL_LEFT  = 1 << 2,
    VIRTUAL_RIGHT = 1 << 3,
    VIRTUAL_A     = 1 << 4,
    VIRTUAL_B     = 1 << 5,
    VIRTUAL_X     = 1 << 6,
    VIRTUAL_Y     = 1 << 7,
    VIRTUAL_START = 1 << 8,
};

// A software "gamepad" driven by the on-screen controls. It is only registered while
// no physical controller is connected, so a real pad always takes over player 1.
struct InputDeviceVirtual : InputDevice {
    void UpdateInput();
    void ProcessInput(int32 controllerID);
    void CloseDevice();

    int32 buttons;
    int32 prevButtons;
};

InputDeviceVirtual *InitVirtualInputDevice();
void RemoveVirtualInputDevice();
void SetVirtualInputMask(int32 mask);

InputDevicePaddleboat *InitPaddleboatInputDevice(uint32 id, uint8 controllerID);
void InitPaddleboatInputAPI();
void ProcessPaddleboatInputDevices();

void PaddleboatStatusCallback(const int32 jid, const Paddleboat_ControllerStatus status, void *);

} // namespace SKU