A SwapRouter02 unwrap of WETH to the router itself no longer warns that WETH may stay in the router: the router accepts ETH only from WETH, so such an unwrap fails unless the router holds no WETH.
