import { Component, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { App } from '../App';
import { tools } from '../tools';
import { connect } from './host';
import './style.css';

class Guard extends Component<{ children: ReactNode }, { broken: boolean }> {
  state = { broken: false };
  static getDerivedStateFromError() {
    return { broken: true };
  }
  render() {
    return this.state.broken ? <p role="alert">Something went wrong. Close this app and open it again.</p> : this.props.children;
  }
}

connect(tools);
createRoot(document.getElementById('root')!).render(<Guard><App /></Guard>);
