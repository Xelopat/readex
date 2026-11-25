import { connect } from './vendor/bitjs/archive/unrar.js'
self.onmessage = ({data}) => connect(data)
